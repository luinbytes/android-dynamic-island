package dev.luinbytes.dynamicisland.core

import android.graphics.Bitmap
import android.graphics.drawable.Icon
import dev.luinbytes.dynamicisland.statusbar.BarFacts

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

    /**
     * The unread stack: messages whose pop ups went by unopened. Beside another activity it
     * rides on the far side of that activity's pill instead of taking a place of its own.
     */
    UNREAD,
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
    LOCK,

    // Append only, at the end: the renderer keeps its drawings by position in this list.
    REPLY,
    SEND,
    ARCHIVE,
    TRASH,
    MIC_OFF,
    KEYPAD,
    VIDEO,
    SNOOZE,
    CAST,
    PHONE_SPEAKER,
    VOLUME_LOW,
    VOLUME_HIGH,
    REWIND,
    FAST_FORWARD,
    BATTERY_SAVER,
    WIFI,
    BLUETOOTH,
    RECORD,
    COPY,
    SCREENSHOT,
    CALENDAR,
    SMARTPHONE,
    DO_NOT_DISTURB,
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

/**
 * A bar made of coloured stretches with markers on it, as Android 16's `Notification.ProgressStyle`
 * draws a ride, a delivery or a route with traffic. Plain values in the bar's own units, already
 * checked by the adapter, so a renderer can draw it as it stands:
 *
 * - [segments] is never empty and every length is above zero. They are laid end to end from the
 *   start of the bar in list order, with a small gap between neighbours, each as wide as its share
 *   of [max]. A bar the app did not divide is one segment as long as the bar.
 * - [max] is the sum of the segment lengths and is above zero.
 * - [progress] is within 0..[max]; [fraction] is the same thing as a share of the bar.
 * - [points] holds at most four markers, each strictly inside the bar (0 < position < [max]), in
 *   the app's order. Each is a dot centred on its position, drawn over the segments.
 * - Every colour is an opaque ARGB value that reads on the black Island.
 *
 * While [indeterminate] the position means nothing: there is one segment, no points, and the bar
 * animates in that segment's colour. The icons are still valid.
 */
data class IslandSegmentedProgress(
    val segments: List<Segment>,
    val points: List<Point> = emptyList(),
    val progress: Int = 0,
    val max: Int = segments.sumOf { it.length },
    val indeterminate: Boolean = false,
    /**
     * True when the bar itself shows how far along it is: the stretch before [progress] is drawn
     * at full strength and the stretch after it faded, as are the points not yet reached. False
     * when every segment keeps its full colour, such as traffic along a route, and only the
     * tracker shows the position.
     */
    val styledByProgress: Boolean = true,
    /** Rides along the bar centred on [progress], such as a car. Drawn as it is, never tinted. */
    val trackerIcon: Bitmap? = null,
    /** Sits before the start of the bar, such as the pick up place. Drawn as it is. */
    val startIcon: Bitmap? = null,
    /** Sits after the end of the bar, such as the destination. Drawn as it is. */
    val endIcon: Bitmap? = null,
) {
    /** One stretch of the bar. [length] is in the same units as [max]. */
    data class Segment(val length: Int, val color: Int)

    /** One marker on the bar. [position] is in the same units as [max]. */
    data class Point(val position: Int, val color: Int)

    /** How far along the bar is, from 0 to 1. */
    val fraction: Float get() = if (max > 0) (progress.toFloat() / max).coerceIn(0f, 1f) else 0f
}

/**
 * A clock the notification asked for. It counts up from [baseElapsedRealtime], or down to it when
 * [countsDown]. The renderer keeps it moving, as it does for [IslandAccessory.Stopwatch] and
 * [IslandAccessory.Countdown].
 */
data class IslandChronometer(val baseElapsedRealtime: Long, val countsDown: Boolean = false)

/**
 * What a mirrored notification carries beyond the basics, for the expanded card to lay out the
 * way the notification shade does: a header of [appIcon], app name and [headerText], then the
 * title and text with [largeIcon] trailing, then the progress bar and the actions.
 *
 * Everything here is as private as the notification's text. The adapter leaves the whole object
 * out while the device is locked and the content is sensitive, and anything else that redacts a
 * card must clear it as well.
 */
data class IslandDetails(
    /**
     * The publishing app's own small icon, monochrome and tinted with the accent. It is here as
     * well as in [IslandContent.icon] because a card may lead with a picture instead.
     */
    val appIcon: IslandIcon? = null,
    /** A short line that belongs after the app name in the header, such as an account name. */
    val headerText: String? = null,
    /**
     * The full text where the notification has more to say than [IslandContent.subtitle]. Drawn
     * in place of the subtitle where two lines fit; the subtitle stays the one line version.
     */
    val longText: String? = null,
    /** The notification's large icon, for the trailing edge of the card. Never tinted. */
    val largeIcon: Bitmap? = null,
    /**
     * The notification's clock, for the card. The compact pill reads [IslandContent.accessory]
     * instead, which holds the same clock unless the app named something more urgent.
     */
    val chronometer: IslandChronometer? = null,
    /**
     * The progress bar in full. [IslandContent.progress] always holds the same position as a
     * plain fraction, so a renderer that only draws a plain bar or a ring needs nothing from here.
     */
    val segmentedProgress: IslandSegmentedProgress? = null,
    /** When the notification was posted, as wall clock time. A message card shows how long ago. */
    val postedAtMillis: Long? = null,
)

/** The small element on the trailing side of the compact pill. */
sealed interface IslandAccessory {
    data object None : IslandAccessory

    /** @param keep shown beside the camera even where the card's text says the same, as a code to copy is */
    data class Label(val text: String, val keep: Boolean = false) : IslandAccessory

    /** Counts down to a monotonic deadline. */
    data class Countdown(val endElapsedRealtime: Long) : IslandAccessory

    /** Counts up from a monotonic start, for calls and stopwatches. */
    data class Stopwatch(val startElapsedRealtime: Long) : IslandAccessory

    /** A time that is not moving, such as a paused timer. */
    data class Frozen(val text: String) : IslandAccessory

    /**
     * @param label a few words after the ring on the pill, such as "until 15:00". A card leaves
     * them out and shows the ring alone: its text says the same thing in full.
     */
    data class Ring(val progress: IslandProgress, val label: String? = null) : IslandAccessory

    /**
     * The bars beside what is playing. They are drawn from these few facts and never from the
     * sound itself: Island does not listen to audio.
     *
     * @param animating true while something is playing
     * @param busy true while the player is loading or skipping, so the bars wait instead of dance
     * @param tempo how fast the bars move, as the playback speed the player reports
     * @param seed picks the pattern, so one track always moves the same way. A number only.
     */
    data class Waveform(
        val animating: Boolean,
        val busy: Boolean = false,
        val tempo: Float = 1f,
        val seed: Int = 0,
    ) : IslandAccessory

    data class Glyph(val glyph: IslandGlyph) : IslandAccessory

    /**
     * The battery of something that is not the phone, such as a pair of headphones: a ring with
     * [percent] beside it. [percent] is within 0..100; the adapter checks it. At [LOW_PERCENT]
     * and under the ring turns [IslandPalette.LOW_CHARGE], so a battery about to run out is
     * noticed. A card, and a pop up pulled open, draw it large under the camera row.
     */
    data class Battery(val percent: Int) : IslandAccessory {
        val low: Boolean get() = percent <= LOW_PERCENT

        /** How full the ring is, from 0 to 1. */
        val fraction: Float get() = percent.coerceIn(0, 100) / 100f

        companion object {
            const val LOW_PERCENT = 20
        }
    }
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
    /**
     * The picture the other app put on its own button. Drawn where the button has room for an
     * icon only; [glyph] wins when both are set, because a built-in drawing always reads.
     */
    val icon: IslandIcon? = null,
    /**
     * True when pressing this on a locked phone would need the phone unlocked first. Such a
     * control is left off a locked phone. See [forDisplay].
     */
    val needsUnlock: Boolean = false,
    /** Set for a switch, which stays where it is when pressed and shows whether it is on. */
    val toggle: IslandToggle? = null,
)

/** Where a switch stands. [spoken] is what a screen reader calls it: "On", or "Vibrate" for the sound. */
data class IslandToggle(val on: Boolean, val spoken: String = if (on) "On" else "Off")

/**
 * A level the user may drag, such as the volume of a speaker being cast to or the brightness of
 * the flashlight. [value] is within 0..[max] and [max] is above zero; the adapter checks both.
 */
data class IslandLevel(val value: Int, val max: Int) {
    /** The level as a share of the bar, from 0 to 1. */
    val fraction: Float get() = if (max > 0) (value.toFloat() / max).coerceIn(0f, 1f) else 0f
}

/**
 * An answer the other app's notification accepts, for a pop up the user pulled open or a
 * notification expanded on its card. It lives only in the content of that and goes with it:
 * nothing here is stored or logged.
 *
 * @param actionId the notification's own reply button, which carries the answer back
 * @param hint what the app wants shown in an empty field, if anything
 * @param freeForm true when the app takes typed text and not only one of [suggestions]
 * @param suggestions at most three short ready answers, in the order to show them
 * @param editBeforeSend true when the app asks that a suggestion is put in the field to be
 * changed, instead of sent on the tap
 */
data class IslandReply(
    val actionId: String,
    val hint: String? = null,
    val freeForm: Boolean = true,
    val suggestions: List<String> = emptyList(),
    val editBeforeSend: Boolean = false,
    /** How many of [suggestions], counted from the end, the phone suggested. The rest are the app's own. */
    val fromPhone: Int = 0,
)

/** The expanded card layout family. */
enum class IslandTemplate {
    MEDIA,
    TIMER,
    CALL,
    PROGRESS,
    STATUS,
    MESSAGE,

    /** The unread stack: one row per conversation, see [IslandContent.unread]. */
    UNREAD,

    /** The phone's notifications: one row per app, see [IslandContent.unread] and [IslandSnapshot.notifications]. */
    NOTIFICATIONS,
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
    /**
     * The picture this is about: a song's cover, or a screenshot just taken. On a [IslandTemplate.STATUS]
     * pop up or card it leads, see [dev.luinbytes.dynamicisland.geometry.IslandCards.pictured].
     */
    val artwork: Bitmap? = null,
    val actions: List<IslandAction> = emptyList(),
    /** True when the text must not be shown on a locked device or in a capture. */
    val sensitive: Boolean = false,
    /** True when tapping can open a destination in the owning app. */
    val canOpen: Boolean = false,
    /** The richer parts of a mirrored notification. Null for everything the Island makes itself. */
    val details: IslandDetails? = null,
    /**
     * One control that belongs to the card as a whole and not to its row of buttons, such as
     * where the sound is playing. Null when there is none.
     */
    val output: IslandAction? = null,
    /** A level to drag, drawn as a slim bar on the open card. Null when there is none. */
    val level: IslandLevel? = null,
    /** Set when the open pop up or the expanded notification can be answered from the Island. Never set on a locked phone. */
    val reply: IslandReply? = null,
    /**
     * A short name the pill shows after its icon, for an activity whose icon and detail alone do
     * not say which one it is, such as the next calendar event. Only on a pill on its own: beside
     * bubbles the pill keeps to its icon. As private as [title].
     */
    val pillLabel: String? = null,
    /**
     * The conversations of the unread stack, most recent first, or the rows of the notifications
     * card in the shade's order. Empty for everything else.
     */
    val unread: List<IslandUnread> = emptyList(),
    /** Set on the pull down glance alone: its card is drawn from this. See [IslandSnapshot.glance]. */
    val glance: IslandGlance? = null,
)

/**
 * One conversation in the unread stack: a message whose pop up went by without being opened,
 * answered or swiped away. [content] is what that pop up showed, so a row is exactly as private
 * as the pop up was, and the lock screen takes from it what it takes from the pop up, see
 * [forDisplay].
 *
 * A row of the notifications card is the same thing for one notification, or for several of one
 * app that share a row and show the newest of them.
 *
 * @param id what a tap on the row sends to the owner as an action: it opens the conversation
 * @param count how many notifications the row stands for
 * @param clearable true when a swipe sideways on the row clears it, see [clearId]
 * @param open true when the row is expanded in its place on the notifications card. [content] then
 * has the notification's buttons and its reply. At most one row is.
 */
data class IslandUnread(
    val id: String,
    val content: IslandContent,
    val count: Int = 1,
    val clearable: Boolean = false,
    val open: Boolean = false,
) {
    /** The action that clears every notification of this row that may be cleared. */
    val clearId: String get() = "$id:clear"

    /** The action of the arrow: a card for each notification of a shared row, or the only one expanded, and folded again. */
    val moreId: String get() = "$id:more"
}

/**
 * What the pull down glance shows when nothing is live: things the phone already knows. Every
 * word is written as the phone writes it before it gets here.
 *
 * @param date the day, such as "Mon 21 Dec"
 * @param event the next event in the calendar, or null when there is none to tell
 * @param batteries the phone's first, then a headset's. Empty when none is known
 * @param status set while Island stands in for the phone's status bar: the glance is then the
 * status card, with the connection and a row of switches
 */
data class IslandGlance(
    val date: String,
    val event: Event? = null,
    val batteries: List<Battery> = emptyList(),
    val status: Status? = null,
) {
    /**
     * What the status card shows besides the date.
     *
     * @param alarm when the next alarm rings, or null when none is set
     * @param lines the battery, the connection and a headset, in that order
     * @param switches in the order they are drawn
     * @param bar what the drawing at the start of each line is drawn from
     * @param panel the controls of the switch that was held, or null while none are open
     */
    data class Status(val alarm: String?, val lines: List<Line>, val switches: List<IslandAction>, val bar: BarFacts, val panel: Panel? = null)

    /** One line of the status card: a drawing, a name and, at the far end, how it is doing. */
    data class Line(val kind: LineKind, val name: String, val detail: String? = null)

    enum class LineKind {
        EVENT,
        BATTERY,
        WIFI,
        MOBILE,
        AIRPLANE,
        HEADPHONES,

        /** A line of room for the open [Panel], which is drawn under the switches. It says nothing itself. */
        PANEL,
    }

    /**
     * Every line of the status card, the next event first, and at the end the room its open
     * [Panel] takes. Empty for the plain glance.
     */
    val lines: List<Line>
        get() = status?.let { card ->
            listOfNotNull(event?.let { Line(LineKind.EVENT, it.title.trim(), it.time.trim()) }) + card.lines +
                List(card.panel?.lines ?: 0) { Line(LineKind.PANEL, "") }
        }.orEmpty()

    /**
     * The controls of one switch of the status card, open under the row of switches.
     *
     * @param id the switch it belongs to
     * @param value how it stands, at the far end of the title
     * @param settings opens the phone's own settings page for it
     * @param needsUnlock true when a locked phone shows only the title, see [forDisplay]
     */
    data class Panel(
        val id: String,
        val title: String,
        val controls: Controls,
        val value: String? = null,
        val settings: IslandAction? = null,
        val needsUnlock: Boolean = false,
    ) {
        /** How many lines of the card it takes: its title, what is under it, and one for the space around them. */
        val lines: Int
            get() = 2 + when (controls) {
                // One bar is drawn thick, and several need room for a finger each.
                is Controls.Sliders -> controls.sliders.size + 1
                is Controls.Rows -> controls.rows.size + if (controls.hint != null) 1 else 0
                is Controls.Choices -> 2
            }
    }

    /** What a [Panel] holds under its title. */
    sealed interface Controls {
        data class Sliders(val sliders: List<Slider>) : Controls

        /** Things that are only looked at, and one line of plain words under them. */
        data class Rows(val rows: List<Row> = emptyList(), val hint: String? = null) : Controls

        /** One of these holds at a time: the one whose [IslandAction.toggle] is on. */
        data class Choices(val choices: List<IslandAction>) : Controls
    }

    /** A level to drag. [min] is the least a finger can set it to. */
    data class Slider(val id: String, val label: String, val level: IslandLevel, val min: Int = 0, val glyph: IslandGlyph? = null)

    /** [current] is the one in use, which stands out. */
    data class Row(val glyph: IslandGlyph, val name: String, val detail: String, val current: Boolean = false)

    /**
     * @param time when it starts, as a time of day
     * @param private true when a locked phone must not show [title], see [forDisplay]
     */
    data class Event(val title: String, val time: String, val private: Boolean = false)

    /** [percent] is within 0..100; the owner checks it. */
    data class Battery(val device: Device, val percent: Int, val charging: Boolean = false) {
        /** At [IslandAccessory.Battery.LOW_PERCENT] and under, and not charging: drawn in [IslandPalette.LOW_CHARGE]. */
        val low: Boolean get() = !charging && percent <= IslandAccessory.Battery.LOW_PERCENT
    }

    enum class Device { PHONE, HEADPHONES }

    /**
     * The glance as the source the engine keeps ready and the renderer draws as a card. It is
     * public: what it says is on the lock screen already, all but a private event's title.
     */
    fun source(revision: Long): IslandSource = IslandSource(
        id = ID,
        kind = IslandSourceKind.SYSTEM,
        lifecycle = IslandLifecycle.ACTIVE,
        revision = revision,
        publisherId = PUBLISHER,
        startedAtMillis = 0L,
        updatedAtMillis = 0L,
        content = IslandContent(
            template = IslandTemplate.STATUS,
            icon = IslandIcon.Glyph(IslandGlyph.CALENDAR),
            accent = IslandPalette.INFO,
            title = date,
            actions = status?.switches.orEmpty(),
            canOpen = true,
            glance = this,
        ),
    )

    companion object {
        /** The ID of the one glance there is. Its prefix names the adapter that owns it. */
        const val ID = "glance:now"
        const val PUBLISHER = "glance"
    }
}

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

    /**
     * The next calendar event, for the minutes around its start. With Live Updates: under music
     * that is playing, which keeps the pill while the event waits as a bubble.
     */
    const val NEXT_UP = LIVE_UPDATE

    /** An activity that stopped updating a while ago. It gives way to everything still alive. */
    const val STALE = 15
    const val SYSTEM = 10

    /** Below everything: the unread stack is a reminder, and rides beside whatever is live. */
    const val UNREAD = 5

    fun forKind(kind: IslandSourceKind): Int = when (kind) {
        IslandSourceKind.CALL -> CALL
        IslandSourceKind.NAVIGATION -> NAVIGATION
        IslandSourceKind.TIMER -> TIMER
        IslandSourceKind.MEDIA -> MEDIA_PLAYING
        IslandSourceKind.LIVE_UPDATE -> LIVE_UPDATE
        IslandSourceKind.PROGRESS -> PROGRESS
        IslandSourceKind.OTHER -> OTHER
        IslandSourceKind.SYSTEM -> SYSTEM
        IslandSourceKind.UNREAD -> UNREAD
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
    /**
     * What the pop up shows once it is pulled open: the same event with its full text and its
     * buttons. Null when there is nothing more to show than [content], so a pull leads nowhere.
     */
    val detail: IslandContent? = null,
    /** True when the pop up matters enough to show where ordinary ones are held back, such as a call. */
    val urgent: Boolean = false,
    /**
     * True when the pop up stays until the user or its app deals with it, such as a ringing
     * alarm. [durationMillis] is then not used.
     */
    val untilDismissed: Boolean = false,
    /**
     * True when a screen reader should read the pop up out as it appears. Only for the phone's
     * own events: Android already announces another app's notification itself.
     */
    val announce: Boolean = false,
)

/**
 * One immutable render input. The collections are unmodifiable copies. [sourcesById] holds every
 * live record; ended ones are removed. [visibleIds] holds at most three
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
    /** Live sources the user swiped away. They come back by themselves; see [IslandStateEngine.setHidden]. */
    val hiddenIds: Set<String> = emptySet(),
    /** True once the user pulled [alert] open. It then shows [IslandAlert.detail]. */
    val alertOpened: Boolean = false,
    /**
     * Buttons the user pressed that the other app has not answered yet, as [pendingKey] values.
     * Kept here and not on [IslandAction], so a source's content stays what its adapter published.
     */
    val pendingActions: Set<String> = emptySet(),
    /**
     * True while the reply field of the pulled open [alert], or of [openNote], is open and the
     * user may be typing. What is typed is not here and is nowhere in the engine: it lives in the
     * renderer's own state and goes when the pop up or card goes. See [IslandStateEngine.beginReply].
     */
    val composing: Boolean = false,
    /**
     * The unread stack while it rides on the far side of the pill, beside the activity there.
     * Null when there is no stack, and when the stack has the pill to itself.
     */
    val unreadId: String? = null,
    /**
     * The pull down glance, kept ready by its owner, or null when there is none to open. It
     * takes no place of its own: it shows only once pulled open from the resting Island, and
     * then it is the one source in [sourcesById] that is not an activity. See [glanceOpen].
     */
    val glance: IslandSource? = null,
    /**
     * The phone's notifications while their card is open, or null. Like the glance it is not an
     * activity and takes no place. See [IslandStateEngine.setNotifications].
     */
    val notifications: IslandSource? = null,
    /**
     * What an open glance or notifications card closes back to, when it was opened from beside the
     * pill of an activity. Null when it was opened from the resting Island. See
     * [IslandStateEngine.besideActivity].
     */
    val behindRestCard: IslandSnapshot? = null,
) {
    val selected: IslandSource? get() = selectedId?.let(sourcesById::get)

    /** True while the glance is the card that is open. */
    val glanceOpen: Boolean get() = glance != null && expandedSourceId == glance.id

    /** True while the open card is the glance or the notifications, which belong to no activity. */
    val restCardOpen: Boolean
        get() = expandedSourceId != null && (expandedSourceId == glance?.id || expandedSourceId == notifications?.id)

    /** The one notification that is expanded on the open notifications card. */
    val openNote: IslandUnread?
        get() = notifications?.takeIf { alert == null && it.id == expandedSourceId }?.content?.unread?.firstOrNull(IslandUnread::open)

    /** What [sourceId] can be answered with where it shows right now: on the pulled open pop up, or on [openNote]. */
    fun replyOn(sourceId: String): IslandReply? =
        if (alert != null) alert.takeIf { alertOpened && it.sourceId == sourceId }?.detail?.reply else openNote?.takeIf { notifications?.id == sourceId }?.content?.reply

    /** This snapshot with [card], which is not an activity, open as its card, as [IslandStateEngine] publishes it. */
    internal fun withRestCard(card: IslandSource): IslandSnapshot = copy(
        sourcesById = sourcesById + (card.id to card),
        visibleIds = listOf(card.id),
        selectedId = card.id,
        selectionOrigin = IslandSelectionOrigin.USER,
        presentation = IslandPresentation.EXPANDED,
        expandedSourceId = card.id,
        queuedCount = 0,
    )

    /**
     * The unread stack whose faces the pill draws on its far side: riding beside the activity
     * in the pill, or in a pill of its own. Null for a card, a pop up and an empty Island.
     */
    val unreadStack: IslandSource?
        get() = when (presentation) {
            IslandPresentation.COMPACT, IslandPresentation.MULTIPLE ->
                (unreadId?.let(sourcesById::get) ?: selected)?.takeIf { it.kind == IslandSourceKind.UNREAD }
            else -> null
        }

    /** True while the press of [actionId] on [sourceId] is waiting for the other app. */
    fun isPending(sourceId: String, actionId: String): Boolean =
        pendingActions.isNotEmpty() && pendingKey(sourceId, actionId) in pendingActions

    /** What the pop up is showing right now, or null when there is none. */
    val alertContent: IslandContent?
        get() = alert?.let { shown -> shown.detail?.takeIf { alertOpened } ?: shown.content }

    /** True when [id] names an activity that may take a slot, hidden by the user or not. */
    fun isRunning(id: String): Boolean =
        sourcesById[id]?.lifecycle.let { it == IslandLifecycle.ACTIVE || it == IslandLifecycle.STALE }

    /** The detached activities next to the pill, in slot order. */
    val bubbleIds: List<String> get() = visibleIds.drop(1)

    val eligibleCount: Int get() = visibleIds.size + queuedCount

    /** True when nothing shows only because the user hid it, so a pull on the camera would bring it back. */
    val idleBecauseHidden: Boolean
        get() = presentation == IslandPresentation.IDLE && hiddenIds.any(::isRunning)

    /**
     * The snapshot a pull down, or a touch and hold, leads to, or null when it leads nowhere. It
     * mirrors what [IslandInteractor] does with that gesture, so the renderer can draw where the
     * finger is heading before anything has changed.
     *
     * A pill opens its card. A pop up opens the card of the activity behind it; a pop up with
     * no activity opens in place to its [IslandAlert.detail], unless the device is [locked] and
     * the text is private. The resting Island opens the [glance], unless it stands in for what
     * the user hid: that comes back instead.
     */
    fun pulledOpen(locked: Boolean): IslandSnapshot? = when (presentation) {
        IslandPresentation.COMPACT, IslandPresentation.MULTIPLE ->
            selectedId?.let { copy(presentation = IslandPresentation.EXPANDED, expandedSourceId = it) }

        IslandPresentation.ALERT -> alert?.let { shown ->
            val activity = shown.sourceId?.takeIf(::isRunning)
            when {
                activity != null -> copy(
                    presentation = IslandPresentation.EXPANDED,
                    alert = null,
                    alertOpened = false,
                    selectedId = activity,
                    selectionOrigin = IslandSelectionOrigin.USER,
                    expandedSourceId = activity,
                    visibleIds = (listOf(activity) + visibleIds.filterNot { it == activity })
                        .take(IslandStateEngine.MAX_VISIBLE_SOURCES),
                    hiddenIds = hiddenIds - activity,
                )
                alertOpened || shown.detail == null || (locked && shown.content.sensitive) -> null
                else -> copy(alertOpened = true)
            }
        }

        IslandPresentation.IDLE -> glance?.takeUnless { idleBecauseHidden }?.let(::withRestCard)

        IslandPresentation.EXPANDED -> null
    }

    /**
     * The snapshot a swipe up on an open card leads to, or null when a swipe up takes the Island
     * away. The glance and the notifications go back into the camera, or to the pill they were
     * opened beside.
     */
    fun pushedClosed(): IslandSnapshot? = when (presentation) {
        IslandPresentation.EXPANDED -> if (restCardOpen) behindRestCard else copy(
            presentation = if (visibleIds.size > 1) IslandPresentation.MULTIPLE else IslandPresentation.COMPACT,
            expandedSourceId = null,
        )
        else -> null
    }
}

/** How one pressed button is named in [IslandSnapshot.pendingActions]. */
fun pendingKey(sourceId: String, actionId: String): String = "$sourceId|$actionId"

/** Routes taps and control presses back to the adapter that published a source. */
interface IslandSourceOwner {
    /** Performs one control. Returns false when the control is no longer available. */
    fun performAction(sourceId: String, actionId: String): Boolean

    /** Opens the activity's destination in its app. Returns false when there is none. */
    fun open(sourceId: String): Boolean

    /** Seeks a [IslandProgress.Playback] source. */
    fun seek(sourceId: String, positionMs: Long): Boolean = false

    /** Sets the [IslandContent.level] of a source. Returns false when it has none to set. */
    fun setLevel(sourceId: String, value: Int): Boolean = false

    /** The switch [actionId] was held: its [IslandGlance.Panel] opens, or folds away when it is the open one. */
    fun hold(sourceId: String, actionId: String): Boolean = false

    /** Sets one [IslandGlance.Slider] of the open panel. Returns false when Android did not take it. */
    fun setSlider(sourceId: String, sliderId: String, value: Int): Boolean = false

    /**
     * Sends [text] through the reply button [actionId] of a source or pop up. [fromChoice] is
     * true when the text is one of the suggestions as offered, false when the user typed or
     * changed it. Returns false when the answer could not be handed over.
     */
    fun reply(sourceId: String, actionId: String, text: String, fromChoice: Boolean): Boolean = false

    /**
     * The user sent away the pop up [alertId], which names [sourceId] as its own: a swipe, a tap
     * that opens it, a touch outside one that was pulled open. Called just before it goes, so
     * the owner can tell it from a pop up that went by unread.
     */
    fun dismissedByUser(sourceId: String, alertId: String) {}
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

    /** Airplane mode while it is on. Named for what it marks, so nothing borrows the timer's colour. */
    const val AIRPLANE: Int = 0xFFFF9F0A.toInt()

    /** Amber, for a battery that is not the phone's and is running low. See [IslandAccessory.Battery]. */
    const val LOW_CHARGE: Int = 0xFFFFB340.toInt()

    /** A calendar event that is about to start. */
    const val CALENDAR: Int = 0xFF7CC8FF.toInt()

    /** A calendar event that has started: the moment to join it. */
    const val CALENDAR_NOW: Int = 0xFF62DACF.toInt()
}
