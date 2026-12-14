package dev.luinbytes.dynamicisland

import dev.luinbytes.dynamicisland.core.IslandLog
import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject

/** Current scheduling and notification capability reported by [TimerAlarmScheduler.reconcile]. */
data class AlarmState(
    val runningTimerCount: Int,
    val scheduledAlarmCount: Int,
    val exactAlarmAccess: Boolean,
    val inexactFallbackUsed: Boolean,
    val alertsEnabled: Boolean,
    val notificationsAvailable: Boolean,
    val notificationPostFailed: Boolean,
    val persistenceHealthy: Boolean,
    val message: String,
)

/** Notification controls whose state validation is performed by [IslandRuntime]. */
internal enum class TimerNotificationAction {
    PAUSE,
    RESUME,
    CLEAR,
}

/**
 * Schedules app-owned timer completion broadcasts and maintains one notification per timer.
 *
 * API 31+ uses exact alarms only while [AlarmManager.canScheduleExactAlarms] is true, with a
 * separate inexact backup that survives exact-alarm access revocation. Otherwise this uses
 * [AlarmManager.setAndAllowWhileIdle], which may be delayed by doze or system alarm limits.
 * Running and paused notifications use a quiet low-importance channel. The finished notification
 * uses its own high-importance channel with sound and vibration, because the importance of an
 * existing channel cannot be raised. Existing channels are never changed or deleted.
 * This class only reads permission state; it never requests permissions.
 */
object TimerAlarmScheduler {
    private data class SchedulerRecord(
        val knownOrders: MutableMap<String, Long> = linkedMapOf(),
        val completionAttempts: MutableSet<Long> = linkedSetOf(),
        val pausedNotificationGenerations: MutableMap<Long, Long> = linkedMapOf(),
    )

    private data class NotificationAccess(
        val manager: NotificationManager?,
        val available: Boolean,
        val reason: String?,
        /** False when the user turned off the finished channel; the countdown can still be shown. */
        val completionAvailable: Boolean = available,
    )

    private val lock = Any()

    /** Reconciles all pending alarms and timer notifications against a repository snapshot. */
    fun reconcile(context: Context, snapshots: List<TimerSnapshot>): AlarmState = synchronized(lock) {
        val appContext = context.applicationContext
        val alarmManager = appContext.getSystemService(AlarmManager::class.java)
        val alertsOptIn = alertsEnabled(appContext)
        val notificationAccess = notificationAccess(appContext)
        val record = readRecord(appContext)
        val byId = snapshots.associateBy(TimerSnapshot::id)
        val currentOrders = byId.mapValues { (_, snapshot) -> snapshot.createdOrder }
        val removedIds = record.knownOrders.keys - currentOrders.keys
        for (id in removedIds) {
            cancelAlarm(appContext, alarmManager, id)
            record.knownOrders[id]?.let { order ->
                cancelTimerNotification(notificationAccess.manager, order)
                record.pausedNotificationGenerations.remove(order)
            }
            record.knownOrders.remove(id)
        }

        val exactAccess = alarmManager != null && canUseExactAlarms(alarmManager)
        val running = snapshots.count { it.state == TimerState.RUNNING }
        // Record an identity before creating its alarm or notification. A failed commit must not
        // leave a resource that a later Clear cannot discover and cancel after process death.
        record.knownOrders.clear()
        record.knownOrders.putAll(currentOrders)
        val retainedOrders = currentOrders.values.toSet()
        record.completionAttempts.retainAll(retainedOrders)
        record.pausedNotificationGenerations.keys.retainAll(retainedOrders)
        if (!writeRecord(appContext, record)) {
            // Repository actions are already durable. Even without a new scheduler record, remove
            // resources that now contradict a pause, completion, or alert opt-out. Keep existing
            // alarms for still-running timers so a transient storage failure cannot drop wakeups.
            for (timer in snapshots) {
                if (timer.state != TimerState.RUNNING || timer.remainingMillis <= 0L) {
                    cancelAlarm(appContext, alarmManager, timer.id)
                }
                if (!alertsOptIn || timer.state != TimerState.RUNNING ||
                    timer.createdOrder in record.pausedNotificationGenerations
                ) {
                    cancelTimerNotification(notificationAccess.manager, timer.createdOrder)
                }
            }
            return@synchronized AlarmState(
                runningTimerCount = running,
                scheduledAlarmCount = 0,
                exactAlarmAccess = exactAccess,
                inexactFallbackUsed = false,
                alertsEnabled = alertsOptIn,
                notificationsAvailable = notificationAccess.available,
                notificationPostFailed = false,
                persistenceHealthy = false,
                message = "Timer alarm identities could not be persisted; retrying while the app is open",
            )
        }

        var exactAllowedForCalls = exactAccess
        var fallbackUsed = false
        var scheduled = 0
        var notificationsFailed = false

        for (timer in snapshots) {
            if (!alertsOptIn) {
                cancelTimerNotification(notificationAccess.manager, timer.createdOrder)
            }
            when (timer.state) {
                TimerState.RUNNING -> {
                    record.pausedNotificationGenerations.remove(timer.createdOrder)
                    if (timer.remainingMillis <= 0L) {
                        cancelAlarm(appContext, alarmManager, timer.id)
                        cancelTimerNotification(notificationAccess.manager, timer.createdOrder)
                        continue
                    }
                    if (alarmManager != null) {
                        try {
                            when (scheduleAlarm(appContext, alarmManager, timer, exactAllowedForCalls)) {
                                AlarmDelivery.EXACT -> scheduled++
                                AlarmDelivery.INEXACT -> {
                                    scheduled++
                                    fallbackUsed = true
                                    exactAllowedForCalls = false
                                }
                            }
                        } catch (_: RuntimeException) {
                            exactAllowedForCalls = false
                        }
                    } else {
                        exactAllowedForCalls = false
                    }
                    if (notificationAccess.available && notificationAccess.manager != null) {
                        if (!postRunningNotification(appContext, notificationAccess.manager, timer)) {
                            notificationsFailed = true
                        }
                    }
                }

                TimerState.PAUSED -> {
                    cancelAlarm(appContext, alarmManager, timer.id)
                    if (notificationAccess.available && notificationAccess.manager != null) {
                        val alreadyPosted = record.pausedNotificationGenerations[timer.createdOrder] == timer.actionGeneration
                        if (!alreadyPosted || hasActiveTimerNotification(notificationAccess.manager, timer.createdOrder)) {
                            if (postPausedNotification(appContext, notificationAccess.manager, timer)) {
                                record.pausedNotificationGenerations[timer.createdOrder] = timer.actionGeneration
                            } else {
                                notificationsFailed = true
                            }
                        }
                    }
                }

                TimerState.FINISHED -> {
                    record.pausedNotificationGenerations.remove(timer.createdOrder)
                    cancelAlarm(appContext, alarmManager, timer.id)
                    if (timer.createdOrder !in record.completionAttempts) {
                        cancelTimerNotification(notificationAccess.manager, timer.createdOrder)
                        if (!attemptCompletion(appContext, timer, notificationAccess, record) &&
                            notificationAccess.completionAvailable
                        ) {
                            notificationsFailed = true
                        }
                    } else {
                        val manager = notificationAccess.manager
                        if (
                            notificationAccess.completionAvailable && manager != null &&
                            hasActiveTimerNotification(manager, timer.createdOrder)
                        ) {
                            // Replace any pre-generation Clear action on an existing completion
                            // notification. Only update notifications Android still considers active:
                            // a dismissed completion must not be resurrected by reconciliation.
                            // This is a quiet refresh: the sound already played on the first post.
                            if (!postCompletionNotification(appContext, manager, timer, alert = false)) {
                                notificationsFailed = true
                            }
                        }
                    }
                }
            }
        }

        val recordStored = writeRecord(appContext, record)

        val messages = buildList {
            if (running == 0) add("No running timers")
            else if (scheduled < running) add("Some timer alarms could not be scheduled")
            if (fallbackUsed) add("Exact alarms unavailable; inexact delivery may be delayed")
            if (!notificationAccess.available) add(notificationAccess.reason ?: "Timer notifications unavailable")
            else if (!notificationAccess.completionAvailable) add("Timer finished notifications are turned off")
            if (notificationsFailed) add("A timer notification could not be posted")
            if (!recordStored) add("Timer alarm identities could not be persisted")
            if (isEmpty()) add("Exact timer alarms scheduled")
        }
        AlarmState(
            runningTimerCount = running,
            scheduledAlarmCount = scheduled,
            exactAlarmAccess = exactAccess,
            inexactFallbackUsed = fallbackUsed,
            alertsEnabled = alertsOptIn,
            notificationsAvailable = notificationAccess.available && !notificationsFailed,
            notificationPostFailed = notificationsFailed,
            persistenceHealthy = recordStored,
            message = messages.joinToString(" · "),
        )
    }

    /**
     * Posts a truthful finished notification once per persisted timer identity. Unavailable access
     * suppresses that expiry, while a transient posting failure remains eligible for reconciliation.
     */
    internal fun postCompletion(context: Context, timer: TimerSnapshot): Boolean = synchronized(lock) {
        if (timer.state != TimerState.FINISHED || timer.createdOrder <= 0L) return@synchronized false
        val appContext = context.applicationContext
        val record = readRecord(appContext)
        if (timer.createdOrder in record.completionAttempts) return@synchronized false

        val access = notificationAccess(appContext)
        if (record.knownOrders[timer.id] != timer.createdOrder) {
            record.knownOrders[timer.id] = timer.createdOrder
            if (!writeRecord(appContext, record)) return@synchronized false
        }
        val posted = attemptCompletion(appContext, timer, access, record)
        writeRecord(appContext, record)
        posted
    }

    private fun attemptCompletion(
        context: Context,
        timer: TimerSnapshot,
        access: NotificationAccess,
        record: SchedulerRecord,
    ): Boolean {
        if (!access.completionAvailable || access.manager == null) {
            // Do not surface an old completion when the user enables alerts much later.
            record.completionAttempts.add(timer.createdOrder)
            return false
        }
        // The countdown shares this ID on the quiet channel. Remove it first so the finished
        // notification is a fresh post on its own channel and alerts.
        cancelTimerNotification(access.manager, timer.createdOrder)
        val posted = postCompletionNotification(context, access.manager, timer, alert = true)
        if (posted) record.completionAttempts.add(timer.createdOrder)
        return posted
    }

    /**
     * True when the finished notification is allowed to make its own sound, so an in-app chime
     * would play on top of it. Reads state only and never creates a channel.
     */
    internal fun completionNotificationSounds(context: Context): Boolean = synchronized(lock) {
        val appContext = context.applicationContext
        try {
            val manager = appContext.getSystemService(NotificationManager::class.java)
                ?: return@synchronized false
            if (!alertsEnabled(appContext) || !manager.areNotificationsEnabled()) return@synchronized false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                appContext.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                return@synchronized false
            }
            val channel = manager.getNotificationChannel(COMPLETION_CHANNEL_ID)
                ?: return@synchronized false
            channel.importance >= NotificationManager.IMPORTANCE_DEFAULT && channel.sound != null
        } catch (_: RuntimeException) {
            false
        }
    }

    internal fun cancelAlarm(context: Context, timerId: String) {
        cancelAlarm(
            context.applicationContext,
            context.applicationContext.getSystemService(AlarmManager::class.java),
            timerId,
        )
    }

    internal fun setAlertsEnabled(context: Context, enabled: Boolean): Boolean =
        context.applicationContext.getSharedPreferences(SETTINGS_PREFERENCES_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ALERTS_ENABLED, enabled).commit()

    private fun alertsEnabled(context: Context): Boolean =
        context.getSharedPreferences(SETTINGS_PREFERENCES_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_ALERTS_ENABLED, false)

    private enum class AlarmDelivery { EXACT, INEXACT }

    private fun scheduleAlarm(
        context: Context,
        manager: AlarmManager,
        timer: TimerSnapshot,
        exactAllowed: Boolean,
    ): AlarmDelivery {
        val nowElapsed = SystemClock.elapsedRealtime()
        val remaining = timer.remainingMillis.coerceAtLeast(1L)
        val trigger = if (remaining > Long.MAX_VALUE - nowElapsed) Long.MAX_VALUE else nowElapsed + remaining
        if (exactAllowed) {
            // Android cancels queued exact alarms and stops this process when exact access is
            // revoked. Keep an independent inexact alarm already in the system for that case.
            val backup = checkNotNull(timerPendingIntent(context, timer.id, create = true, backup = true))
            manager.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, trigger, backup)
            try {
                val exact = checkNotNull(timerPendingIntent(context, timer.id, create = true))
                manager.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, trigger, exact)
                IslandLog.log("timer", "alarm set for timer:${timer.id} exact with backup, in ${remaining}ms at +$trigger")
                return AlarmDelivery.EXACT
            } catch (error: RuntimeException) {
                // Exact access can change between the check and call; the backup remains queued.
                cancelAlarmVariant(context, manager, timer.id, backup = false)
                IslandLog.log("timer", "exact alarm refused for timer:${timer.id} (${error.javaClass.simpleName}), backup stays")
                return AlarmDelivery.INEXACT
            }
        }
        val pendingIntent = checkNotNull(timerPendingIntent(context, timer.id, create = true))
        manager.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, trigger, pendingIntent)
        cancelAlarmVariant(context, manager, timer.id, backup = true)
        IslandLog.log("timer", "alarm set for timer:${timer.id} approximate, in ${remaining}ms at +$trigger")
        return AlarmDelivery.INEXACT
    }

    private fun canUseExactAlarms(manager: AlarmManager): Boolean =
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            true
        } else {
            try {
                manager.canScheduleExactAlarms()
            } catch (_: RuntimeException) {
                false
            }
        }

    private fun cancelAlarm(context: Context, manager: AlarmManager?, timerId: String) {
        for (backup in listOf(false, true)) {
            cancelAlarmVariant(context, manager, timerId, backup)
        }
    }

    private fun cancelAlarmVariant(context: Context, manager: AlarmManager?, timerId: String, backup: Boolean) {
        val pendingIntent = timerPendingIntent(context, timerId, create = false, backup = backup) ?: return
        IslandLog.log("timer", "alarm cancelled for timer:$timerId backup=$backup")
        manager?.cancel(pendingIntent)
        pendingIntent.cancel()
    }

    private fun timerPendingIntent(context: Context, timerId: String, create: Boolean, backup: Boolean = false): PendingIntent? {
        val data = Uri.Builder()
            .scheme("dynamicisland")
            .authority(if (backup) "timer-backup" else "timer")
            .appendPath(timerId)
            .build()
        val intent = Intent(context, TimerAlarmReceiver::class.java)
            .setAction(ACTION_TIMER_ALARM)
            .setData(data)
        val flags = PendingIntent.FLAG_IMMUTABLE or if (create) {
            PendingIntent.FLAG_UPDATE_CURRENT
        } else {
            PendingIntent.FLAG_NO_CREATE
        }
        return PendingIntent.getBroadcast(context, timerId.hashCode(), intent, flags)
    }

    private fun notificationAccess(context: Context): NotificationAccess {
        val manager = context.getSystemService(NotificationManager::class.java)
            ?: return NotificationAccess(null, false, "Notification service unavailable")
        if (!alertsEnabled(context)) {
            return NotificationAccess(manager, false, "Timer alerts are off")
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return NotificationAccess(manager, false, "Notification permission is not granted")
        }
        if (!manager.areNotificationsEnabled()) {
            return NotificationAccess(manager, false, "App notifications are disabled")
        }
        var channel = manager.getNotificationChannel(CHANNEL_ID)
        if (channel == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_LOW),
            )
            channel = manager.getNotificationChannel(CHANNEL_ID)
        }
        if (channel == null || channel.importance == NotificationManager.IMPORTANCE_NONE) {
            return NotificationAccess(manager, false, "Timer notification channel is disabled")
        }
        var completion = manager.getNotificationChannel(COMPLETION_CHANNEL_ID)
        if (completion == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    COMPLETION_CHANNEL_ID,
                    COMPLETION_CHANNEL_NAME,
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply {
                    description = "Sound and vibration when a timer ends"
                    setSound(
                        RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build(),
                    )
                    enableVibration(true)
                    lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                },
            )
            completion = manager.getNotificationChannel(COMPLETION_CHANNEL_ID)
        }
        val completionAvailable =
            completion != null && completion.importance != NotificationManager.IMPORTANCE_NONE
        return NotificationAccess(manager, true, null, completionAvailable)
    }

    private fun postRunningNotification(
        context: Context,
        manager: NotificationManager,
        timer: TimerSnapshot,
    ): Boolean {
        val deadlineWall = safeAdd(System.currentTimeMillis(), timer.remainingMillis.coerceAtLeast(0L))
        val notification = baseBuilder(context, timer)
            .setContentTitle(timer.label)
            .setContentText("Timer running")
            .setWhen(deadlineWall)
            .setShowWhen(true)
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
            .setOngoing(true)
            .setAutoCancel(false)
            .addAction(notificationAction(context, timer, "Pause", TimerNotificationAction.PAUSE, TimerState.RUNNING))
            .build()
        return notify(manager, timer.createdOrder, notification)
    }

    private fun postPausedNotification(
        context: Context,
        manager: NotificationManager,
        timer: TimerSnapshot,
    ): Boolean {
        val notification = baseBuilder(context, timer)
            .setContentTitle("${timer.label} paused")
            .setContentText("${formatDuration(timer.remainingMillis)} remaining")
            .setShowWhen(false)
            .setUsesChronometer(false)
            .setOngoing(false)
            .setAutoCancel(true)
            .addAction(notificationAction(context, timer, "Resume", TimerNotificationAction.RESUME, TimerState.PAUSED))
            .addAction(notificationAction(context, timer, "Clear", TimerNotificationAction.CLEAR, TimerState.PAUSED))
            .build()
        return notify(manager, timer.createdOrder, notification)
    }

    private fun postCompletionNotification(
        context: Context,
        manager: NotificationManager,
        timer: TimerSnapshot,
        alert: Boolean,
    ): Boolean {
        val notification = baseBuilder(context, timer, COMPLETION_CHANNEL_ID)
            .setOnlyAlertOnce(!alert)
            .setContentTitle("Timer finished")
            .setContentText(timer.label)
            .setShowWhen(false)
            .setUsesChronometer(false)
            .setOngoing(false)
            .setAutoCancel(true)
            .addAction(notificationAction(context, timer, "Clear", TimerNotificationAction.CLEAR, TimerState.FINISHED))
            .build()
        return notify(manager, timer.createdOrder, notification)
    }

    private fun baseBuilder(
        context: Context,
        timer: TimerSnapshot,
        channelId: String = CHANNEL_ID,
    ): Notification.Builder =
        Notification.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_island)
            .setContentIntent(contentIntent(context, timer))
            .setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setOnlyAlertOnce(true)

    private fun contentIntent(context: Context, timer: TimerSnapshot): PendingIntent {
        val data = Uri.Builder()
            .scheme("dynamicisland")
            .authority("timer-details")
            .appendPath(timer.id)
            .build()
        val intent = Intent(context, MainActivity::class.java)
            .setData(data)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(
            context,
            notificationId(timer.createdOrder),
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun notificationAction(
        context: Context,
        timer: TimerSnapshot,
        title: String,
        action: TimerNotificationAction,
        expectedState: TimerState,
    ): Notification.Action = Notification.Action.Builder(
        Icon.createWithResource(context, R.drawable.ic_island),
        title,
        notificationActionIntent(context, timer, action, expectedState),
    ).build()

    private fun notificationActionIntent(
        context: Context,
        timer: TimerSnapshot,
        action: TimerNotificationAction,
        expectedState: TimerState,
    ): PendingIntent {
        val data = Uri.Builder()
            .scheme("dynamicisland")
            .authority("timer-action")
            .appendPath(timer.id)
            .appendPath(action.name)
            .appendPath(expectedState.name)
            .appendPath(timer.actionGeneration.toString())
            .build()
        val intent = Intent(context, TimerAlarmReceiver::class.java)
            .setAction(ACTION_TIMER_NOTIFICATION)
            .setData(data)
        val requestCode = (((timer.id.hashCode() * 31 + action.ordinal) * 31 + expectedState.ordinal) * 31) +
            timer.actionGeneration.hashCode()
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun notify(manager: NotificationManager, createdOrder: Long, notification: Notification): Boolean =
        try {
            manager.notify(notificationId(createdOrder), notification)
            true
        } catch (_: RuntimeException) {
            false
        }

    private fun cancelTimerNotification(manager: NotificationManager?, createdOrder: Long) {
        if (manager == null || createdOrder <= 0L) return
        try {
            manager.cancel(notificationId(createdOrder))
        } catch (_: RuntimeException) {
            // The notification may already have been removed by the user or system.
        }
    }

    private fun hasActiveTimerNotification(manager: NotificationManager, createdOrder: Long): Boolean =
        try {
            manager.activeNotifications.any { it.id == notificationId(createdOrder) }
        } catch (_: RuntimeException) {
            false
        }

    private fun notificationId(createdOrder: Long): Int {
        val slot = (createdOrder - 1L) % NOTIFICATION_ID_RANGE
        return NOTIFICATION_ID_BASE + (slot * 2L).toInt()
    }

    private fun safeAdd(left: Long, right: Long): Long =
        if (right > Long.MAX_VALUE - left) Long.MAX_VALUE else left + right

    private fun formatDuration(millis: Long): String {
        val seconds = millis.coerceAtLeast(0L) / 1_000L +
            if (millis > 0L && millis % 1_000L != 0L) 1L else 0L
        val hours = seconds / 3_600L
        val minutes = (seconds % 3_600L) / 60L
        val rest = seconds % 60L
        return if (hours > 0L) "$hours:${minutes.toString().padStart(2, '0')}:${rest.toString().padStart(2, '0')}"
        else "${minutes.toString().padStart(2, '0')}:${rest.toString().padStart(2, '0')}"
    }

    private fun readRecord(context: Context): SchedulerRecord {
        val encoded = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
            .getString(KEY_RECORD, null) ?: return SchedulerRecord()
        return try {
            val root = JSONObject(encoded)
            val known = root.optJSONObject(JSON_KNOWN_ORDERS) ?: JSONObject()
            val orders = linkedMapOf<String, Long>()
            val keys = known.keys()
            while (keys.hasNext()) {
                val id = keys.next()
                val order = known.optLong(id, 0L)
                if (id.isNotBlank() && order > 0L) orders[id] = order
            }
            val completed = root.optJSONArray(JSON_COMPLETION_ATTEMPTS) ?: JSONArray()
            val attempts = linkedSetOf<Long>()
            for (index in 0 until completed.length()) {
                val order = completed.optLong(index, 0L)
                if (order > 0L) attempts += order
            }
            val paused = root.optJSONObject(JSON_PAUSED_NOTIFICATION_GENERATIONS) ?: JSONObject()
            val pausedGenerations = linkedMapOf<Long, Long>()
            val pausedKeys = paused.keys()
            while (pausedKeys.hasNext()) {
                val order = pausedKeys.next().toLongOrNull() ?: continue
                val generation = paused.optLong(order.toString(), -1L)
                if (order > 0L && generation >= 0L) pausedGenerations[order] = generation
            }
            SchedulerRecord(orders, attempts, pausedGenerations)
        } catch (_: Exception) {
            SchedulerRecord()
        }
    }

    private fun writeRecord(context: Context, record: SchedulerRecord): Boolean {
        val known = JSONObject()
        for ((id, order) in record.knownOrders) known.put(id, order)
        val attempts = JSONArray()
        record.completionAttempts.sorted().forEach(attempts::put)
        val paused = JSONObject()
        for ((order, generation) in record.pausedNotificationGenerations) {
            paused.put(order.toString(), generation)
        }
        val encoded = JSONObject()
            .put(JSON_KNOWN_ORDERS, known)
            .put(JSON_COMPLETION_ATTEMPTS, attempts)
            .put(JSON_PAUSED_NOTIFICATION_GENERATIONS, paused)
            .toString()
        return context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_RECORD, encoded)
            .commit()
    }

    internal const val ACTION_TIMER_ALARM = "dev.luinbytes.dynamicisland.action.TIMER_ALARM"
    internal const val ACTION_TIMER_NOTIFICATION = "dev.luinbytes.dynamicisland.action.TIMER_NOTIFICATION"
    private const val PREFERENCES_NAME = "timer_alarm_scheduler_v1"
    private const val KEY_RECORD = "record"
    private const val SETTINGS_PREFERENCES_NAME = "island_settings_v1"
    private const val KEY_ALERTS_ENABLED = "timer_alerts_enabled"
    private const val CHANNEL_ID = "app_owned_timers"
    private const val CHANNEL_NAME = "Timers"
    // A separate ID because the importance of the quiet channel above cannot be raised in place.
    private const val COMPLETION_CHANNEL_ID = "timer_finished_v1"
    private const val COMPLETION_CHANNEL_NAME = "Timer finished"
    private const val NOTIFICATION_ID_BASE = 500_000_000
    private const val NOTIFICATION_ID_RANGE = (Int.MAX_VALUE.toLong() - NOTIFICATION_ID_BASE) / 2L

    private const val JSON_KNOWN_ORDERS = "knownOrders"
    private const val JSON_COMPLETION_ATTEMPTS = "completionAttempts"
    private const val JSON_PAUSED_NOTIFICATION_GENERATIONS = "pausedNotificationGenerations"
}
