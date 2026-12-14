package dev.luinbytes.dynamicisland.core

import android.graphics.Bitmap
import android.graphics.drawable.Icon

/** The broad origin of an Island source. A publisher may own multiple source IDs. */
enum class IslandSourceKind {
    TIMER,
    MEDIA,
    CALL,
    NAVIGATION,
    PROGRESS,
    LIVE_UPDATE,
    SYSTEM,
    OTHER,
}

/** Source lifecycle is independent of whether the source currently has a visible Island slot. */
enum class IslandLifecycle {
    PENDING,
    ACTIVE,
    STALE,
    ENDED,
    DISMISSED,
    UNAVAILABLE,
}

enum class IslandPresentation {
    /** Nothing to show. The renderer may still draw the optional idle pill around the cutout. */
    IDLE,

    /** One activity: leading and trailing content on either side of the sensor. */
    COMPACT,

    /** Several activities: the selected one in the pill, the others as detached bubbles. */
    MULTIPLE,

    /** The selected activity's full card. */
    EXPANDED,

    /** A short-lived banner for a momentary event. Returns to the previous presentation. */
    ALERT,
}

enum class IslandSelectionOrigin {
    AUTOMATIC,
    USER,
}

/** Built-in glyphs. Drawn by the renderer; adapters never ship artwork for these. */
enum class IslandGlyph {
    APP,
    TIMER,
    MUSIC,
    PLAY,
    PAUSE,
    NEXT,
    PREVIOUS,
    PHONE,
    PHONE_END,
    BOLT,
    BATTERY_LOW,
    BATTERY_FULL,
    FLASHLIGHT,
    BELL,
    BELL_OFF,
    VIBRATE,
    HEADPHONES,
    SPEAKER,
    NAVIGATION,
    DOWNLOAD,
    MOON,
    AIRPLANE,
    CLOSE,
    CHECK,
    MESSAGE,
    REPLAY,
    OPEN,
}

/** What identifies an activity at a glance. */
sealed interface IslandIcon {
    /** A built-in glyph tinted with the activity accent. */
    data class Glyph(val glyph: IslandGlyph) : IslandIcon

    /** A bitmap such as album art, a contact photo or a notification large icon. */
    data class Image(val bitmap: Bitmap, val circular: Boolean = false) : IslandIcon

    /** A platform icon from another app, usually a monochrome notification small icon. */
    data class Platform(val icon: Icon, val packageName: String, val tintable: Boolean = true) : IslandIcon

    /** The launcher icon of an installed app. */
    data class App(val packageName: String) : IslandIcon
}

/** Live progress. Time-based variants are interpolated by the renderer, never by the adapter. */
sealed interface IslandProgress {
    data object Indeterminate : IslandProgress

    data class Fraction(val value: Float) : IslandProgress

    /** Media playback. Position advances at [speed] from [updatedElapsedRealtime]. */
    data class Playback(
        val positionMs: Long,
        val durationMs: Long,
        val speed: Float,
        val updatedElapsedRealtime: Long,
        val seekable: Boolean,
    ) : IslandProgress

    /** A running countdown between two monotonic instants. */
    data class Timed(val startElapsedRealtime: Long, val endElapsedRealtime: Long) : IslandProgress
}

/** The small element on the trailing side of the compact pill. */
sealed interface IslandAccessory {
    data object None : IslandAccessory

    data class Label(val text: String) : IslandAccessory

    /** Counts down to a monotonic deadline. */
    data class Countdown(val endElapsedRealtime: Long) : IslandAccessory

    /** Counts up from a monotonic start, for calls and stopwatches. */
    data class Stopwatch(val startElapsedRealtime: Long) : IslandAccessory

    /** A time that is not moving, such as a paused timer. */
    data class Frozen(val text: String) : IslandAccessory

    data class Ring(val progress: IslandProgress) : IslandAccessory

    data class Waveform(val animating: Boolean) : IslandAccessory

    data class Glyph(val glyph: IslandGlyph) : IslandAccessory
}

enum class IslandActionRole {
    NORMAL,
    PRIMARY,
    POSITIVE,
    DESTRUCTIVE,
}

/** One control on the expanded card. [id] is routed back to the adapter that owns the source. */
data class IslandAction(
    val id: String,
    val label: String,
    val glyph: IslandGlyph? = null,
    val role: IslandActionRole = IslandActionRole.NORMAL,
    val enabled: Boolean = true,
)

/** The expanded card layout family. */
enum class IslandTemplate {
    MEDIA,
    TIMER,
    CALL,
    PROGRESS,
    STATUS,
    MESSAGE,
}

enum class IslandHaptic {
    NONE,
    LIGHT,
    CONFIRM,
    ALERT,
}

/** Everything the renderer needs to draw one activity. Held only in memory. */
data class IslandContent(
    val template: IslandTemplate,
    val icon: IslandIcon,
    /** ARGB foreground accent. The island body itself is always black. */
    val accent: Int,
    val title: String,
    val subtitle: String? = null,
    /** The human name of the publishing app, when it is not this app. */
    val appLabel: String? = null,
    val accessory: IslandAccessory = IslandAccessory.None,
    val progress: IslandProgress? = null,
    val artwork: Bitmap? = null,
    val actions: List<IslandAction> = emptyList(),
    /** True when the text must not be shown on a locked device or in a capture. */
    val sensitive: Boolean = false,
    /** True when tapping can open a destination in the owning app. */
    val canOpen: Boolean = false,
)

/**
 * One activity or session. `id` is the stable identity of that activity, not of its publisher.
 * Publishers increment `revision` for every accepted change and use a new ID for a new activity
 * after a terminal lifecycle. The ID prefix up to the first ':' names the owning adapter.
 */
data class IslandSource(
    val id: String,
    val kind: IslandSourceKind,
    val lifecycle: IslandLifecycle,
    val revision: Long,
    val publisherId: String,
    val startedAtMillis: Long,
    val updatedAtMillis: Long,
    val content: IslandContent,
    /** Higher wins the main slot. See [IslandPriority]. */
    val priority: Int = IslandPriority.forKind(kind),
) {
    val title: String get() = content.title
    val detail: String? get() = content.subtitle
}

/** Versioned cross-source ordering. One place, so a new source type cannot invent its own rank. */
object IslandPriority {
    const val CALL = 100
    const val TIMER_FINISHED = 90
    const val NAVIGATION = 70
    const val TIMER = 60
    const val MEDIA_PLAYING = 50
    const val LIVE_UPDATE = 45
    const val PROGRESS = 40
    const val MEDIA_PAUSED = 30
    const val OTHER = 20
    const val SYSTEM = 10

    fun forKind(kind: IslandSourceKind): Int = when (kind) {
        IslandSourceKind.CALL -> CALL
        IslandSourceKind.NAVIGATION -> NAVIGATION
        IslandSourceKind.TIMER -> TIMER
        IslandSourceKind.MEDIA -> MEDIA_PLAYING
        IslandSourceKind.LIVE_UPDATE -> LIVE_UPDATE
        IslandSourceKind.PROGRESS -> PROGRESS
        IslandSourceKind.OTHER -> OTHER
        IslandSourceKind.SYSTEM -> SYSTEM
    }
}

/**
 * A momentary event shown as a banner: plugged in, ringer changed, a message arrived. An alert is
 * not an activity. It never takes a slot and disappears on its own.
 */
data class IslandAlert(
    /** Alerts with the same ID replace each other instead of queueing. */
    val id: String,
    val content: IslandContent,
    val durationMillis: Long = 3_000L,
    val haptic: IslandHaptic = IslandHaptic.LIGHT,
    /** When set, tapping the alert opens this source through its owner. */
    val sourceId: String? = null,
)

/**
 * One immutable render input. The collections are unmodifiable copies. [sourcesById] holds every
 * known record, including terminal ones with content scrubbed. [visibleIds] holds at most three
 * eligible IDs; the first is the selected activity shown in the pill.
 */
data class IslandSnapshot(
    val version: Long,
    val policyVersion: String,
    val sourcesById: Map<String, IslandSource>,
    val visibleIds: List<String>,
    val selectedId: String?,
    val selectionOrigin: IslandSelectionOrigin,
    val presentation: IslandPresentation,
    val expandedSourceId: String?,
    val alert: IslandAlert?,
    /** Eligible activities that did not get a visible slot. */
    val queuedCount: Int,
) {
    val selected: IslandSource? get() = selectedId?.let(sourcesById::get)

    /** The detached activities next to the pill, in slot order. */
    val bubbleIds: List<String> get() = visibleIds.drop(1)

    val eligibleCount: Int get() = visibleIds.size + queuedCount
}

/** Routes taps and control presses back to the adapter that published a source. */
interface IslandSourceOwner {
    /** Performs one control. Returns false when the control is no longer available. */
    fun performAction(sourceId: String, actionId: String): Boolean

    /** Opens the activity's destination in its app. Returns false when there is none. */
    fun open(sourceId: String): Boolean

    /** Seeks a [IslandProgress.Playback] source. */
    fun seek(sourceId: String, positionMs: Long): Boolean = false
}

/** Colours shared by adapters so the same kind of activity always looks the same. */
object IslandPalette {
    const val WHITE: Int = 0xFFFFFFFF.toInt()
    const val TIMER: Int = 0xFFFF9F0A.toInt()
    const val MEDIA: Int = 0xFFFF375F.toInt()
    const val CALL: Int = 0xFF30D158.toInt()
    const val DANGER: Int = 0xFFFF453A.toInt()
    const val CHARGE: Int = 0xFF30D158.toInt()
    const val WARNING: Int = 0xFFFFD60A.toInt()
    const val INFO: Int = 0xFF64D2FF.toInt()
    const val NAVIGATION: Int = 0xFF0A84FF.toInt()
    const val FOCUS: Int = 0xFFBF5AF2.toInt()
}
