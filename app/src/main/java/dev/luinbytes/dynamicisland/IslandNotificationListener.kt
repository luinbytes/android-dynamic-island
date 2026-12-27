package dev.luinbytes.dynamicisland

import dev.luinbytes.dynamicisland.core.IslandLog
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import dev.luinbytes.dynamicisland.sources.NotificationSource
import dev.luinbytes.dynamicisland.statusbar.StatusBarReplacement

/**
 * The app's window onto other apps' notifications. It only observes: it never marks anything as
 * seen and never cancels or snoozes on its own. Everything it hears goes to [NotificationSource],
 * and to [StatusBarReplacement] for the icons on Island's own status bar.
 */
class IslandNotificationListener : NotificationListenerService() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var connected = false

    override fun onListenerConnected() {
        super.onListenerConnected()
        onMain {
            connected = true
            IslandLog.log("listener", "onListenerConnected")
            IslandRuntime.onListenerConnection(true, this)
        }
    }

    override fun onListenerDisconnected() {
        IslandLog.log("listener", "onListenerDisconnected")
        onMain(::disconnect)
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        IslandLog.log("listener", "listener service destroyed")
        onMain(::disconnect)
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?, rankingMap: RankingMap?) {
        if (sbn == null) return
        onMain {
            if (connected) {
                // First, because the notifications card lists what the status bar counts.
                StatusBarReplacement.onPosted(sbn, rankingMap)
                NotificationSource.onNotificationPosted(sbn, rankingMap)
            }
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?, rankingMap: RankingMap?, reason: Int) {
        if (sbn == null) return
        onMain {
            if (connected) {
                StatusBarReplacement.onRemoved(sbn, rankingMap)
                NotificationSource.onNotificationRemoved(sbn, rankingMap, reason)
            }
        }
    }

    override fun onNotificationRankingUpdate(rankingMap: RankingMap?) {
        if (rankingMap == null) return
        onMain {
            if (connected) {
                StatusBarReplacement.onRanking(rankingMap)
                NotificationSource.onNotificationRankingUpdate(rankingMap)
            }
        }
    }

    private fun disconnect() {
        if (connected) {
            connected = false
            IslandRuntime.onListenerConnection(false, null)
        }
        requestRebindIfAllowed(applicationContext)
    }

    /** The framework documents these callbacks as main-thread, but nothing downstream tolerates less. */
    private inline fun onMain(crossinline block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post { block() }
    }

    companion object {
        private const val REBIND_INTERVAL_MS = 30_000L

        @Volatile
        private var lastRebindAt = 0L

        /**
         * Asks the system to bind the listener again after it dropped the connection, which some
         * phones do when they trim background apps. Throttled so a system that keeps refusing is
         * not asked in a loop.
         */
        private fun requestRebindIfAllowed(context: Context) {
            val now = SystemClock.elapsedRealtime()
            if (lastRebindAt != 0L && now - lastRebindAt < REBIND_INTERVAL_MS) {
                IslandLog.log("listener", "rebind not asked: asked ${now - lastRebindAt}ms ago")
                return
            }
            val component = ComponentName(context, IslandNotificationListener::class.java)
            try {
                if (!hasAccess(context, component)) {
                    IslandLog.log("listener", "rebind not asked: notification access is off")
                    return
                }
                lastRebindAt = now
                requestRebind(component)
                IslandLog.log("listener", "rebind asked")
            } catch (error: RuntimeException) {
                IslandLog.log("listener", "rebind failed: ${error.javaClass.simpleName}")
                // The next time the app is opened the system binds the listener again anyway.
            }
        }

        private fun hasAccess(context: Context, component: ComponentName): Boolean {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                val manager = context.getSystemService(NotificationManager::class.java)
                return manager?.isNotificationListenerAccessGranted(component) == true
            }
            val enabled = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
            return enabled.orEmpty().split(':').any { ComponentName.unflattenFromString(it) == component }
        }
    }
}
