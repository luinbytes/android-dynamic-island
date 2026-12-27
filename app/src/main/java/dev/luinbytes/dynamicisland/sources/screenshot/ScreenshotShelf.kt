package dev.luinbytes.dynamicisland.sources.screenshot

import android.graphics.Bitmap
import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandAction
import dev.luinbytes.dynamicisland.core.IslandActionRole
import dev.luinbytes.dynamicisland.core.IslandAlert
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandHaptic
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandPalette
import dev.luinbytes.dynamicisland.core.IslandTemplate
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToLong

/**
 * A screenshot the phone has finished saving, as the photo library reports it. Its name and
 * folder are read only to tell that it is one, and are not kept. It is held until the next
 * screenshot or until Island stops listening, and nothing of it is logged.
 *
 * @param id the photo library's number for it, which its content link ends in
 * @param addedAtSeconds when the library took it in, in seconds of the wall clock
 */
internal data class Screenshot(
    val id: Long,
    val mimeType: String,
    val sizeBytes: Long,
    val addedAtSeconds: Long,
) {
    companion object {
        /** The folders phones save their screenshots in, as the photo library names them. */
        private val FOLDERS = listOf("pictures/screenshots/", "dcim/screenshots/")

        /**
         * The screenshot one row of the photo library describes, or null when the row is not
         * one: saved somewhere else, or missing what the pop up needs.
         */
        fun of(id: Long, relativePath: String?, mimeType: String?, sizeBytes: Long, addedAtSeconds: Long): Screenshot? {
            val folder = relativePath?.trim()?.lowercase(Locale.ROOT)?.trimEnd('/')?.plus('/') ?: return null
            if (FOLDERS.none { folder.startsWith(it) }) return null
            val type = mimeType?.takeIf { it.startsWith("image/") } ?: return null
            return Screenshot(id, type, max(0L, sizeBytes), addedAtSeconds)
        }
    }
}

/**
 * Tells which screenshots are news. The photo library says "something changed" several times
 * for one file, and asking again gives the same answer: a screenshot is news once, and only
 * when it was saved after Island started watching and in the last [FRESH_SECONDS].
 */
internal class ScreenshotWatch(private val sinceSeconds: Long) {
    /** Those already shown, by ID, with when each was saved, so they can be let go once too old to matter. */
    private val seen = HashMap<Long, Long>()

    /** The newest of [found] that is news at [nowSeconds], or null. None of them is news again. */
    fun next(found: List<Screenshot>, nowSeconds: Long): Screenshot? {
        val from = max(sinceSeconds, nowSeconds - FRESH_SECONDS)
        seen.values.removeAll { it < from }
        val news = found.filter { it.addedAtSeconds >= from && it.id !in seen }
        news.forEach { seen[it.id] = it.addedAtSeconds }
        return news.maxWithOrNull(compareBy<Screenshot> { it.addedAtSeconds }.thenBy { it.id })
    }

    companion object {
        /** A screenshot older than this when it is noticed is not "just taken" any more. */
        const val FRESH_SECONDS = 10L
    }
}

/**
 * The screenshot shelf: right after a screenshot, a pop up with the picture and "Saved". Pulled
 * open it shows the picture larger with Share, Edit and Delete. It comes and goes like any
 * other pop up and holds nothing up.
 */
internal object ScreenshotShelf {
    /** One shelf at a time: a new screenshot takes the place of the last one's pop up. */
    const val ALERT_ID = "screenshot"
    const val ACTION_SHARE = "share"
    const val ACTION_EDIT = "edit"
    const val ACTION_DELETE = "delete"

    /** As long as a message pop up stays, which the pop up length setting scales. */
    const val DURATION_MS = 4_500L

    const val TITLE = "Screenshot"

    fun sourceId(id: Long): String = "screenshot:$id"

    /**
     * The pop up for [shot], with its [thumbnail] when one could be made. [canDelete] is false
     * where Android has no prompt to delete another app's picture, before Android 11.
     *
     * The picture is private, like a message: on a locked phone the pop up says only that a
     * screenshot was saved, and it cannot be pulled open. Every button needs the phone unlocked.
     */
    fun alert(shot: Screenshot, thumbnail: Bitmap?, canDelete: Boolean): IslandAlert {
        val glance = IslandContent(
            template = IslandTemplate.STATUS,
            icon = IslandIcon.Glyph(IslandGlyph.SCREENSHOT),
            accent = IslandPalette.INFO,
            title = TITLE,
            // Named for the lock screen, which shows the name and nothing else.
            appLabel = TITLE,
            accessory = IslandAccessory.Label("Saved"),
            artwork = thumbnail,
            sensitive = true,
            canOpen = true,
        )
        val actions = listOfNotNull(
            IslandAction(ACTION_SHARE, "Share", role = IslandActionRole.PRIMARY, needsUnlock = true),
            IslandAction(ACTION_EDIT, "Edit", needsUnlock = true),
            IslandAction(ACTION_DELETE, "Delete", needsUnlock = true).takeIf { canDelete },
        )
        return IslandAlert(
            id = ALERT_ID,
            content = glance,
            durationMillis = DURATION_MS,
            // The phone has already flashed and sounded for the screenshot.
            haptic = IslandHaptic.NONE,
            sourceId = sourceId(shot.id),
            detail = glance.copy(accessory = IslandAccessory.None, subtitle = sizeLabel(shot.sizeBytes), actions = actions),
        )
    }

    /** How large a file is, the way the phone's Files app says it: "860 KB", "1.2 MB", "14 MB". */
    fun sizeLabel(bytes: Long): String {
        // The unit goes by what is shown: 999,500 bytes would round to "1000 KB" and 9,950,000 to "10.0 MB".
        if (bytes < 999_500L) return "${max(1L, (bytes / 1_000.0).roundToLong())} KB"
        val megabytes = bytes / 1_000_000.0
        return if (bytes < 9_950_000L) String.format(Locale.ROOT, "%.1f MB", megabytes) else "${megabytes.roundToLong()} MB"
    }
}
