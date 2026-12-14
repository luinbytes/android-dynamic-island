package dev.luinbytes.dynamicisland.overlay

import android.accessibilityservice.AccessibilityService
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

    override fun onDestroy() {
        IslandOverlay.onAccessibilityService(null)
        super.onDestroy()
    }
}
