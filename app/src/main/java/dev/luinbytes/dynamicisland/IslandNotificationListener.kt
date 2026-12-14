package dev.luinbytes.dynamicisland

import android.service.notification.NotificationListenerService

/** Placeholder: replaced by the notification work package. */
class IslandNotificationListener : NotificationListenerService() {
    override fun onListenerConnected() {
        super.onListenerConnected()
        IslandRuntime.onListenerConnection(true, this)
    }

    override fun onListenerDisconnected() {
        IslandRuntime.onListenerConnection(false, null)
        super.onListenerDisconnected()
    }
}
