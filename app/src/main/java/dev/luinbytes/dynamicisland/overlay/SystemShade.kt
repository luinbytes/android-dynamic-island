package dev.luinbytes.dynamicisland.overlay

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.util.Log
import android.view.accessibility.AccessibilityWindowInfo
import dev.luinbytes.dynamicisland.core.IslandLog

/**
 * One window as Android lists it for an accessibility service: what kind it is, the part of the
 * screen it takes touches in, and whether it has a title. Which app a window belongs to and what
 * the title says are left out on purpose. The app is only told through the window's content, which
 * Island never asks for.
 *
 * @property type one of `AccessibilityWindowInfo.TYPE_*`
 */
internal data class ListedWindow(
    val type: Int,
    val titled: Boolean,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
)

/** Reads the list of open windows. The only use Island makes of what the service may read. */
internal object WindowList {
    /** Empty when the service may not see the list, or when asking fails. */
    fun read(service: AccessibilityService): List<ListedWindow> = try {
        val bounds = Rect()
        service.windows.map { window ->
            window.getBoundsInScreen(bounds)
            ListedWindow(window.type, !window.title.isNullOrEmpty(), bounds.left, bounds.top, bounds.right, bounds.bottom)
        }
    } catch (error: RuntimeException) {
        Log.w(TAG, "The open windows could not be listed", error)
        IslandLog.log("shade", "windows could not be listed: ${IslandLog.failure(error)}")
        emptyList()
    }
}

/**
 * Recognises Android's own notification shade and Quick Settings in the list of open windows.
 *
 * Android draws both in one window of its own, which is there all the time. While they are closed
 * the window is invisible and not listed. For a banner it takes touches in the banner only. From
 * the first pull until the shade has closed again it takes them on the whole screen, so what is
 * under it, the app and the status bar included, is no longer listed.
 *
 * The power menu is also a system window over the whole screen. Android gives it a title and the
 * shade none (AOSP 14 to 16), which is all that tells them apart without reading their content.
 */
internal object ShadeRule {
    enum class Sight {
        /** The shade's window covers the screen. That is the lock screen too, while the phone is locked. */
        COVERS,

        /** An app shows, so nothing covers it. */
        GONE,

        /** Something else covers the screen, such as the power menu or a dialog a Quick Settings tile opened. */
        UNSEEN,
    }

    /** The shade covers all of the screen. The rest is for rounding. A banner is never near it. */
    private const val COVER = 0.9f

    /** An empty list tells nothing, and counts as [Sight.GONE] so that the pill shows. */
    fun sight(windows: List<ListedWindow>, screenWidth: Int, screenHeight: Int): Sight = when {
        windows.any { isShade(it, screenWidth, screenHeight) } -> Sight.COVERS
        windows.isEmpty() || windows.any { it.type == AccessibilityWindowInfo.TYPE_APPLICATION } -> Sight.GONE
        else -> Sight.UNSEEN
    }

    /** The system windows in numbers for the debug log, so a phone whose shade differs can be told from it. */
    fun shape(windows: List<ListedWindow>): String {
        val system = windows.filter { it.type == AccessibilityWindowInfo.TYPE_SYSTEM }
        return "windows=${windows.size} system=" +
            system.map { "[${it.left},${it.top} ${it.right},${it.bottom}]${if (it.titled) " titled" else ""}" }
    }

    private fun isShade(window: ListedWindow, screenWidth: Int, screenHeight: Int): Boolean =
        window.type == AccessibilityWindowInfo.TYPE_SYSTEM && !window.titled && screenWidth > 0 && screenHeight > 0 &&
            window.right - window.left >= screenWidth * COVER && window.bottom - window.top >= screenHeight * COVER
}

/**
 * Whether Android's shade is open, from one look at the windows to the next. The lock screen is
 * the same window as the shade, and still covers the screen for a moment after the unlock, so what
 * covered a locked phone is not the shade until it has gone once.
 */
internal class ShadeWatch {
    var open = false
        private set
    private var fromLockScreen = false

    var sight = ShadeRule.Sight.GONE
        private set

    fun look(seen: ShadeRule.Sight, locked: Boolean) {
        sight = seen
        if (seen == ShadeRule.Sight.GONE) {
            open = false
            fromLockScreen = false
            return
        }
        if (locked) fromLockScreen = true
        // Behind something else the shade may still be there, so an open one stays open.
        open = !fromLockScreen && (open || seen == ShadeRule.Sight.COVERS)
    }

    /** Nothing tells about windows any more. */
    fun reset() = look(ShadeRule.Sight.GONE, locked = false)
}
