package dev.luinbytes.dynamicisland.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.luinbytes.dynamicisland.MainActivity
import dev.luinbytes.dynamicisland.R
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSettingsStore

/**
 * Holds the process in the foreground so aggressive battery managers leave the Island alone.
 * It does no work of its own: the quiet ongoing notification is the whole point.
 */
class IslandKeepAliveService : Service() {

    override fun onCreate() {
        super.onCreate()
        running = true
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // startForegroundService() obliges us to go foreground even when the setting was turned
        // off again before this ran, so promote first and decide afterwards.
        val promoted = enterForeground()
        if (!promoted || !wanted(IslandSettingsStore.settings)) {
            if (promoted) stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        super.onDestroy()
    }

    private fun enterForeground(): Boolean = try {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        true
    } catch (error: RuntimeException) {
        // ForegroundServiceStartNotAllowedException (API 31+) when the system restarts us in the
        // background, or SecurityException when the type is refused. The Island still works
        // without the service; IslandKeepAliveService.sync is tried again later.
        Log.w(TAG, "Could not enter the foreground", error)
        false
    }

    private fun buildNotification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager != null && manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_MIN).apply {
                    description = CHANNEL_DESCRIPTION
                    setShowBadge(false)
                    enableLights(false)
                    enableVibration(false)
                    setSound(null, null)
                    lockscreenVisibility = Notification.VISIBILITY_SECRET
                },
            )
        }
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_island)
            .setContentTitle("Island is running")
            .setContentText("Tap to open Island")
            .setContentIntent(open)
            .setOngoing(true)
            .setShowWhen(false)
            .setLocalOnly(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setVisibility(Notification.VISIBILITY_SECRET)
            .build()
    }

    companion object {
        private const val TAG = "Island"
        private const val CHANNEL_ID = "island_keep_alive"
        private const val CHANNEL_NAME = "Keep Island running"
        private const val CHANNEL_DESCRIPTION = "A quiet notification that stops your phone from closing Island."

        // Timer notifications start at 500 000 000, so a small ID can never collide.
        private const val NOTIFICATION_ID = 41

        /**
         * Whether the service is really up, which the setting alone cannot say: Android can
         * refuse to start it from the background. Observable, for the app's status screens.
         */
        var running by mutableStateOf(false)
            private set

        private fun wanted(settings: IslandSettings) = settings.enabled && settings.persistentService

        /** Starts or stops the service to match the current settings. */
        fun sync(context: Context) {
            val app = context.applicationContext
            val intent = Intent(app, IslandKeepAliveService::class.java)
            try {
                if (wanted(IslandSettingsStore.settings)) {
                    if (!running) app.startForegroundService(intent)
                } else {
                    app.stopService(intent)
                }
            } catch (error: RuntimeException) {
                // Background starts are refused on API 31+ (ForegroundServiceStartNotAllowedException
                // is an IllegalStateException). The next try comes when the app is opened, when the
                // Island next appears on screen, or when a timer alarm fires.
                Log.w(TAG, "Could not change the keep-alive service", error)
            }
        }
    }
}
