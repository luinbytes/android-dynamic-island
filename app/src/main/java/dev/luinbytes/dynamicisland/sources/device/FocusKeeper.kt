package dev.luinbytes.dynamicisland.sources.device

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.edit
import dev.luinbytes.dynamicisland.core.IslandLog
import dev.luinbytes.dynamicisland.sources.DeviceSource

/**
 * Keeps the one [FocusSession] there can be on disk, and an alarm at its end, so Do Not Disturb
 * goes off on time even when Android stopped Island or the phone slept through the end. Both
 * steps are safe to repeat: keeping the same session again writes the same values and replaces
 * the alarm with itself.
 */
internal class FocusKeeper(context: Context) {
    private val app = context.applicationContext
    private val store = app.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun load(): FocusSession? {
        val ends = store.getLong(KEY_ENDS, 0L)
        if (ends <= 0L) return null
        return FocusSession(store.getLong(KEY_STARTED, ends), ends, store.getBoolean(KEY_SEEN_ON, false))
    }

    /** Stores [session] and wakes Island at its end, or at [wakeAtMillis], or forgets both when it is null. */
    fun keep(session: FocusSession?, wakeAtMillis: Long? = null) {
        if (session == null) {
            store.edit { clear() }
            alarms()?.cancel(wake())
            return
        }
        store.edit {
            putLong(KEY_STARTED, session.startedAtMillis)
            putLong(KEY_ENDS, session.endsAtMillis)
            putBoolean(KEY_SEEN_ON, session.seenOn)
        }
        schedule(wakeAtMillis ?: session.endsAtMillis)
    }

    /**
     * Exact where Android allows it without asking the user: before Android 12, and from then on
     * while Island is not battery optimised. Otherwise Android may deliver it some minutes late
     * while the phone sleeps; the screen coming on catches up at once (see [DeviceSource.onScreenOn]).
     * Lint asks for the exact alarm permission here. The decision on Island's timers keeps that
     * permission out, and [AlarmManager.canScheduleExactAlarms] is true without it while Island is
     * not battery optimised.
     */
    @SuppressLint("MissingPermission")
    private fun schedule(endsAtMillis: Long) {
        val alarms = alarms() ?: return
        val wake = wake()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarms.canScheduleExactAlarms()) {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, endsAtMillis, wake)
            return
        }
        try {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, endsAtMillis, wake)
        } catch (_: SecurityException) {
            // Battery optimisation came back between the check and the call.
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, endsAtMillis, wake)
        }
    }

    private fun alarms(): AlarmManager? = app.getSystemService(AlarmManager::class.java)

    private fun wake(): PendingIntent = PendingIntent.getBroadcast(
        app,
        0,
        Intent(app, FocusEndReceiver::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private companion object {
        const val FILE = "island_focus_v1"
        const val KEY_STARTED = "started_at"
        const val KEY_ENDS = "ends_at"
        const val KEY_SEEN_ON = "seen_on"
    }
}

/**
 * The alarm at the end of a [FocusSession]. Not exported: only that alarm sends it. Island's
 * start has already handed the stored session to [DeviceSource], which ends one that is due.
 */
class FocusEndReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        IslandLog.log("device", "do not disturb for a while: alarm at its end")
        DeviceSource.onFocusDue()
    }
}
