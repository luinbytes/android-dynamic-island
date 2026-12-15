package dev.luinbytes.dynamicisland.overlay

import dev.luinbytes.dynamicisland.core.IslandLog
import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent

/**
 * Exists only to draw the Island above the status bar and on the lock screen. It requests no
 * event types and cannot read window content.
 */
class IslandAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        IslandLog.log("accessibility", "service connected")
        IslandOverlay.onAccessibilityService(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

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
