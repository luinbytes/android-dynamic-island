package dev.luinbytes.dynamicisland.overlay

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
        IslandOverlay.onAccessibilityService(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        release()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        release()
        super.onDestroy()
    }

    /**
     * The system can connect a replacement before it tears this instance down, so only report
     * the loss when the overlay is still using this one.
     */
    private fun release() {
        if (IslandOverlay.isHostedBy(this)) IslandOverlay.onAccessibilityService(null)
    }
}
