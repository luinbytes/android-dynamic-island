package dev.luinbytes.dynamicisland

import android.app.NotificationManager
import android.content.Context
import dev.luinbytes.dynamicisland.core.IslandLog

/**
 * Island once had timers of its own. They are gone: it only shows the timers other apps run,
 * such as the Clock app's. This clears what an earlier version left on the phone, so an update
 * does not keep a "Timers" notification category, a stale countdown notification or stored
 * timers around. Every step is safe to repeat and does nothing on a fresh install.
 */
internal object RemovedTimers {
    /** Preference files only the timers wrote. */
    internal val PREFERENCE_FILES = listOf("app_owned_timers_v1", "timer_alarm_scheduler_v1")

    /** Notification channels only the timers posted to. Deleting a channel also clears what it shows. */
    internal val CHANNELS = listOf("app_owned_timers", "timer_finished_v1")

    /** Timer keys in files that hold other settings too: file name to key. */
    internal val STRAY_KEYS = listOf(
        "island_settings_v1" to "timer_alerts_enabled",
        "island_settings_v2" to "timer_sound",
    )

    /** Returns how many leftovers were found and removed. */
    fun cleanUp(context: Context): Int {
        val app = context.applicationContext
        var removed = 0
        for (name in PREFERENCE_FILES) {
            removed += attempt {
                val had = app.getSharedPreferences(name, Context.MODE_PRIVATE).all.isNotEmpty()
                app.deleteSharedPreferences(name)
                had
            }
        }
        for ((file, key) in STRAY_KEYS) {
            removed += attempt {
                val store = app.getSharedPreferences(file, Context.MODE_PRIVATE)
                val had = store.contains(key)
                if (had) store.edit().remove(key).apply()
                had
            }
        }
        val manager = app.getSystemService(NotificationManager::class.java)
        for (id in CHANNELS) {
            removed += attempt {
                val had = manager?.getNotificationChannel(id) != null
                if (had) manager?.deleteNotificationChannel(id)
                had
            }
        }
        if (removed > 0) IslandLog.log("app", "cleared $removed leftovers of the removed in app timers")
        return removed
    }

    private inline fun attempt(step: () -> Boolean): Int = try {
        if (step()) 1 else 0
    } catch (_: RuntimeException) {
        0
    }
}
