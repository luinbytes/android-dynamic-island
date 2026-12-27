package dev.luinbytes.dynamicisland.overlay

import dev.luinbytes.dynamicisland.core.IslandLog
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Intent
import android.view.accessibility.AccessibilityEvent

/**
 * Exists to draw the Island above the status bar and on the lock screen, and to notice Android's
 * own shade so that the Island can step aside for it.
 *
 * For that it hears one kind of event, that the set of open windows changed, which carries no
 * text and names no app, and looks at the list of windows ([WindowList]). Android only gives the
 * list to a service that may also read what is in the windows. Island never does: nothing here
 * may ask for a window's root, a node or an event's source.
 */
class IslandAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        val seesWindows = (serviceInfo?.capabilities ?: 0) and AccessibilityServiceInfo.CAPABILITY_CAN_RETRIEVE_WINDOW_CONTENT != 0
        IslandLog.log("accessibility", "service connected, seesWindows=$seesWindows")
        IslandOverlay.onAccessibilityService(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) IslandOverlay.onWindowsChanged(this)
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        IslandLog.log("accessibility", "service unbound")
        release()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        IslandLog.log("accessibility", "service destroyed")
        release()
        super.onDestroy()
    }

    /**
     * The system can connect a replacement before it tears this instance down, so only report
     * the loss when the overlay is still using this one.
     */
    private fun release() {
        val hosting = IslandOverlay.isHostedBy(this)
        if (!hosting) IslandLog.log("accessibility", "not the hosting instance, nothing to release")
        if (hosting) IslandOverlay.onAccessibilityService(null)
    }
}
