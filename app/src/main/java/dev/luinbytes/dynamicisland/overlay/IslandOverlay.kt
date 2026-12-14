package dev.luinbytes.dynamicisland.overlay

import android.accessibilityservice.AccessibilityService
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** What the overlay is doing right now, for the app's status and diagnostics screens. */
data class OverlayStatus(
    val showing: Boolean = false,
    /** A short human-readable reason, such as "Showing", "Waiting for an activity" or "Overlay permission is off". */
    val reason: String = "Not started",
    val geometry: String = "",
)

/** Placeholder: replaced by the overlay work package. */
object IslandOverlay {
    var status by mutableStateOf(OverlayStatus())
        private set

    fun initialize(context: Context) = Unit

    /** Re-evaluates whether the window should exist and where; safe to call at any time. */
    fun sync() = Unit

    /** The accessibility service connected (non-null) or went away (null). */
    fun onAccessibilityService(service: AccessibilityService?) = Unit
}
