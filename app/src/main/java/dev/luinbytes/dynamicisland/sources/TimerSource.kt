package dev.luinbytes.dynamicisland.sources

import dev.luinbytes.dynamicisland.core.IslandLog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.luinbytes.dynamicisland.AlarmState
import dev.luinbytes.dynamicisland.AppTimerRepository
import dev.luinbytes.dynamicisland.MainActivity
import dev.luinbytes.dynamicisland.TimerAlarmScheduler
import dev.luinbytes.dynamicisland.TimerNotificationAction
import dev.luinbytes.dynamicisland.TimerSnapshot
import dev.luinbytes.dynamicisland.TimerState
import dev.luinbytes.dynamicisland.core.DiagnosticLine
import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandAction
import dev.luinbytes.dynamicisland.core.IslandActionRole
import dev.luinbytes.dynamicisland.core.IslandAdapter
import dev.luinbytes.dynamicisland.core.IslandAlert
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandHaptic
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandLifecycle
import dev.luinbytes.dynamicisland.core.IslandPalette
import dev.luinbytes.dynamicisland.core.IslandPriority
import dev.luinbytes.dynamicisland.core.IslandProgress
import dev.luinbytes.dynamicisland.core.IslandSettingsStore
import dev.luinbytes.dynamicisland.core.IslandSource
import dev.luinbytes.dynamicisland.core.IslandSourceKind
import dev.luinbytes.dynamicisland.core.IslandStateEngine
import dev.luinbytes.dynamicisland.core.IslandTemplate
import java.io.Closeable
import java.util.Locale

/** Timers owned by this app: countdowns with monotonic deadlines that survive restarts. */
object TimerSource : IslandAdapter {
    override val idPrefix = "timer"
    const val ACTION_PAUSE = "pause"
    const val ACTION_RESUME = "resume"
    const val ACTION_CLEAR = "clear"
    const val ACTION_RESTART = "restart"
    private const val PUBLISHER = "dev.luinbytes.dynamicisland"

    private lateinit var appContext: Context
    private lateinit var repository: AppTimerRepository
    private var subscription: Closeable? = null
    private val revisions = HashMap<String, Long>()
    private val published = HashMap<String, IslandContent>()
    private val deadlines = HashMap<String, Long>()
    private var previousStates = emptyMap<String, TimerState>()
    // Timers whose finish was already announced in this process, so an alarm does not repeat it.
    private val announced = HashSet<String>()
    private val retryHandler = Handler(Looper.getMainLooper())
    private val retry = Runnable { reconcileAlarms() }

    var timers by mutableStateOf<List<TimerSnapshot>>(emptyList())
        private set
    var alarmState by mutableStateOf<AlarmState?>(null)
        private set

    override fun start(context: Context) {
        appContext = context.applicationContext
        repository = AppTimerRepository(appContext)
        subscription = repository.observe(::onTimersChanged)
    }

    fun startTimer(durationMillis: Long, label: String = "Timer"): String = repository.start(durationMillis, label)

    fun pause(id: String): Boolean = repository.pause(id)

    fun resume(id: String): Boolean = repository.resume(id)

    fun cancel(id: String): Boolean = repository.cancel(id)

    fun displayName(timer: TimerSnapshot): String =
        if (timer.label == "Timer") "Timer" else timer.label

    fun reconcileAlarms() {
        reconcile(repository.snapshot())
    }

    fun setAlertsEnabled(enabled: Boolean): Boolean {
        if (!TimerAlarmScheduler.setAlertsEnabled(appContext, enabled)) return false
        reconcileAlarms()
        return true
    }

    fun onAlarm(context: Context, timerId: String) {
        val snapshots = repository.snapshot()
        reconcileAlarms()
        val finished = snapshots.firstOrNull { it.id == timerId && it.state == TimerState.FINISHED }
        if (finished == null) {
            IslandLog.log("timer", "alarm for timer:$timerId ignored: state=${snapshots.firstOrNull { it.id == timerId }?.state}")
            return
        }
        TimerAlarmScheduler.postCompletion(context, finished)
        // A process started by this alarm finds the timer already finished and never observes the
        // change, so announce here. Only the timer whose alarm just fired is announced: an old
        // finished timer must not pop up again on every process start.
        if (finished.id !in announced) announceFinished(finished)
    }

    internal fun onNotificationAction(
        timerId: String,
        action: TimerNotificationAction,
        expectedState: TimerState,
        expectedGeneration: Long,
    ): Boolean {
        val current = repository.snapshot().firstOrNull { it.id == timerId }
        if (current?.state != expectedState || current.actionGeneration != expectedGeneration) {
            IslandLog.log("timer", "notification button $action on timer:$timerId is out of date: state=${current?.state}")
            reconcileAlarms()
            return false
        }
        val changed = try {
            when (action) {
                TimerNotificationAction.PAUSE ->
                    expectedState == TimerState.RUNNING && repository.pause(timerId)
                TimerNotificationAction.RESUME ->
                    expectedState == TimerState.PAUSED && repository.resume(timerId)
                TimerNotificationAction.CLEAR ->
                    expectedState in setOf(TimerState.PAUSED, TimerState.FINISHED) && repository.cancel(timerId)
            }
        } catch (_: RuntimeException) {
            false
        }
        IslandLog.log("timer", "notification button $action on timer:$timerId changed=$changed")
        if (!changed) reconcileAlarms()
        return changed
    }

    override fun performAction(sourceId: String, actionId: String): Boolean {
        val timerId = sourceId.removePrefix("timer:")
        val timer = repository.snapshot().firstOrNull { it.id == timerId } ?: return false
        return when (actionId) {
            ACTION_PAUSE -> timer.state == TimerState.RUNNING && repository.pause(timerId)
            ACTION_RESUME -> timer.state == TimerState.PAUSED && repository.resume(timerId)
            ACTION_CLEAR -> repository.cancel(timerId)
            ACTION_RESTART -> {
                repository.cancel(timerId)
                repository.start(timer.durationMillis, timer.label)
                true
            }
            else -> false
        }
    }

    override fun open(sourceId: String): Boolean {
        val timerId = sourceId.removePrefix("timer:")
        val intent = Intent(appContext, MainActivity::class.java)
            .setData(Uri.parse("dynamicisland://timer-details/$timerId"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return try {
            appContext.startActivity(intent)
            true
        } catch (_: RuntimeException) {
            false
        }
    }

    override fun onForeground() = reconcileAlarms()

    override fun diagnostics(): List<DiagnosticLine> {
        val state = alarmState
        return listOf(
            DiagnosticLine("Timers", "${timers.size} stored"),
            DiagnosticLine(
                "Timer timing",
                when {
                    state == null -> "not checked yet"
                    state.exactAlarmAccess -> "exact"
                    else -> "approximate (exact alarms not allowed)"
                },
                state?.exactAlarmAccess,
            ),
        )
    }

    private fun reconcile(snapshots: List<TimerSnapshot>) {
        val state = TimerAlarmScheduler.reconcile(appContext, snapshots)
        // Counts and switches only. A timer's label is the user's own words and stays out.
        IslandLog.log(
            "timer",
            "alarms reconciled: timers=${snapshots.size} running=${state.runningTimerCount} " +
                "scheduled=${state.scheduledAlarmCount} exact=${state.exactAlarmAccess} " +
                "inexactFallback=${state.inexactFallbackUsed} alerts=${state.alertsEnabled} " +
                "notifications=${state.notificationsAvailable} postFailed=${state.notificationPostFailed} " +
                "stored=${state.persistenceHealthy}",
        )
        alarmState = state
        retryHandler.removeCallbacks(retry)
        if (!state.persistenceHealthy || state.notificationPostFailed) retryHandler.postDelayed(retry, 10_000L)
    }

    private fun onTimersChanged(current: List<TimerSnapshot>) {
        timers = current
        val now = SystemClock.elapsedRealtime()
        val states = current.associate { it.id to it.state }
        if (states != previousStates) {
            for (timer in current) {
                val before = previousStates[timer.id]
                if (before != timer.state) {
                    IslandLog.log(
                        "timer",
                        "timer:${timer.id} ${before ?: "new"} to ${timer.state} " +
                            "remaining=${timer.remainingMillis}ms of ${timer.durationMillis}ms",
                    )
                }
            }
            for (gone in previousStates.keys - states.keys) IslandLog.log("timer", "timer:$gone removed")
            reconcile(current)
            for (timer in current) {
                if (timer.state != TimerState.FINISHED) continue
                TimerAlarmScheduler.postCompletion(appContext, timer)
                val before = previousStates[timer.id]
                if (before != null && before != TimerState.FINISHED) announceFinished(timer)
            }
        }

        val ids = current.mapTo(HashSet()) { it.id }
        for (timer in current) {
            val sourceId = "timer:${timer.id}"
            val content = contentFor(timer, now)
            if (published[sourceId] == content) continue
            published[sourceId] = content
            val revision = (revisions[sourceId] ?: 0L) + 1L
            revisions[sourceId] = revision
            IslandStateEngine.upsert(
                IslandSource(
                    id = sourceId,
                    kind = IslandSourceKind.TIMER,
                    lifecycle = IslandLifecycle.ACTIVE,
                    revision = revision,
                    publisherId = PUBLISHER,
                    startedAtMillis = timer.createdOrder,
                    updatedAtMillis = now,
                    content = content,
                    priority = if (timer.state == TimerState.FINISHED) {
                        IslandPriority.TIMER_FINISHED
                    } else {
                        IslandPriority.TIMER
                    },
                ),
            )
        }
        for (removed in previousStates.keys - ids) {
            val sourceId = "timer:$removed"
            val revision = (revisions.remove(sourceId) ?: 0L) + 1L
            published.remove(sourceId)
            deadlines.remove(removed)
            announced.remove(removed)
            IslandStateEngine.remove(sourceId, revision)
        }
        previousStates = states
    }

    private fun contentFor(timer: TimerSnapshot, now: Long): IslandContent {
        val name = displayName(timer)
        return when (timer.state) {
            TimerState.RUNNING -> {
                // Keep one deadline per run so a tick does not publish a new, near-identical one.
                val fresh = now + timer.remainingMillis
                val cached = deadlines[timer.id]
                val end = if (cached != null && kotlin.math.abs(cached - fresh) < 1_500L) cached else fresh
                deadlines[timer.id] = end
                IslandContent(
                    template = IslandTemplate.TIMER,
                    icon = IslandIcon.Glyph(IslandGlyph.TIMER),
                    accent = IslandPalette.TIMER,
                    title = name,
                    subtitle = "Running",
                    accessory = IslandAccessory.Countdown(end),
                    progress = IslandProgress.Timed(end - timer.durationMillis, end),
                    actions = listOf(
                        IslandAction(ACTION_PAUSE, "Pause", IslandGlyph.PAUSE, IslandActionRole.PRIMARY),
                        IslandAction(ACTION_CLEAR, "Cancel", IslandGlyph.CLOSE),
                    ),
                    canOpen = true,
                )
            }
            TimerState.PAUSED -> {
                deadlines.remove(timer.id)
                IslandContent(
                    template = IslandTemplate.TIMER,
                    icon = IslandIcon.Glyph(IslandGlyph.TIMER),
                    accent = IslandPalette.TIMER,
                    title = name,
                    subtitle = "Paused",
                    accessory = IslandAccessory.Frozen(formatDuration(timer.remainingMillis)),
                    progress = IslandProgress.Fraction(
                        1f - (timer.remainingMillis.toFloat() / timer.durationMillis.coerceAtLeast(1L)),
                    ),
                    actions = listOf(
                        IslandAction(ACTION_RESUME, "Resume", IslandGlyph.PLAY, IslandActionRole.PRIMARY),
                        IslandAction(ACTION_CLEAR, "Cancel", IslandGlyph.CLOSE),
                    ),
                    canOpen = true,
                )
            }
            TimerState.FINISHED -> {
                deadlines.remove(timer.id)
                IslandContent(
                    template = IslandTemplate.TIMER,
                    icon = IslandIcon.Glyph(IslandGlyph.TIMER),
                    accent = IslandPalette.TIMER,
                    title = name,
                    subtitle = "Finished",
                    accessory = IslandAccessory.Frozen("0:00"),
                    progress = IslandProgress.Fraction(1f),
                    actions = listOf(
                        IslandAction(ACTION_RESTART, "Repeat", IslandGlyph.REPLAY, IslandActionRole.PRIMARY),
                        IslandAction(ACTION_CLEAR, "Dismiss", IslandGlyph.CHECK),
                    ),
                    canOpen = true,
                )
            }
        }
    }

    private fun announceFinished(timer: TimerSnapshot) {
        announced.add(timer.id)
        IslandLog.log("timer", "announcing timer:${timer.id} finished, sound=${IslandSettingsStore.settings.timerSound}")
        IslandStateEngine.postAlert(
            IslandAlert(
                id = "timer-finished:${timer.id}",
                content = IslandContent(
                    template = IslandTemplate.STATUS,
                    icon = IslandIcon.Glyph(IslandGlyph.TIMER),
                    accent = IslandPalette.TIMER,
                    title = "${displayName(timer)} finished",
                    subtitle = formatDuration(timer.durationMillis),
                ),
                durationMillis = 5_000L,
                haptic = IslandHaptic.ALERT,
                sourceId = "timer:${timer.id}",
            ),
        )
        // The finished notification brings its own sound; the chime is for when it cannot.
        if (IslandSettingsStore.settings.timerSound &&
            !TimerAlarmScheduler.completionNotificationSounds(appContext)
        ) {
            TimerChime.play(appContext)
        }
    }

    fun formatDuration(millis: Long): String {
        val seconds = (millis.coerceAtLeast(0L) + 999L) / 1_000L
        val hours = seconds / 3_600L
        val minutes = (seconds % 3_600L) / 60L
        val rest = seconds % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, rest)
        } else {
            String.format(Locale.US, "%d:%02d", minutes, rest)
        }
    }
}
