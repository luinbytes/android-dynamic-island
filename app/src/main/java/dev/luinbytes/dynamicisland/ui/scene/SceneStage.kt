package dev.luinbytes.dynamicisland.ui.scene

import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandGlance
import dev.luinbytes.dynamicisland.core.IslandLifecycle
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandSnapshot
import dev.luinbytes.dynamicisland.core.IslandUnread
import dev.luinbytes.dynamicisland.core.forDisplay
import dev.luinbytes.dynamicisland.geometry.CardPlan
import dev.luinbytes.dynamicisland.geometry.CardRowKind
import dev.luinbytes.dynamicisland.geometry.IslandCards
import dev.luinbytes.dynamicisland.geometry.IslandLayout
import dev.luinbytes.dynamicisland.geometry.PlatformTextWidth

internal enum class StageFamily { COMPACT, EXPANDED, ALERT }

/**
 * What the body is showing: one activity or one pop up, in one size family, with the layout it
 * was resolved against. Two stages with the same [key] are the same thing updating in place;
 * a different key is a different thing and gets a transition.
 */
internal data class Stage(
    val family: StageFamily,
    val id: String,
    /** The activity that buttons and seeking act on. Null for a pop up with no activity behind it. */
    val sourceId: String?,
    val content: IslandContent,
    /** True when [content] had its private details removed for the lock screen. */
    val redacted: Boolean,
    val layout: IslandLayout,
    /** What a card or pop up shows and in which rows. Null for the compact pill. */
    val plan: CardPlan? = null,
    /**
     * Other running activities that the pill itself has to count, because no bubble could be
     * placed to carry the "+N". Zero when a bubble shows it, and for cards and pop ups.
     */
    val uncounted: Int = 0,
    /** The IDs of the buttons that were pressed and wait for their app. See [IslandSnapshot.pendingActions]. */
    val pending: Set<String> = emptySet(),
    /**
     * True for an activity whose app stopped updating it a while ago. It is drawn dimmed and
     * nothing is written about it: only a screen reader is told, see [stageDescription].
     */
    val stale: Boolean = false,
    /**
     * True for a pop up a screen reader reads out as it appears: the phone's own news, as it
     * arrives. Never an app's notification, which Android has already announced itself.
     */
    val announce: Boolean = false,
    /**
     * True for a pulled open pop up, or the notifications card with one expanded, whose reply field
     * is open: its buttons have given their row to the field. Never on a locked phone. See [IslandSnapshot.composing].
     */
    val composing: Boolean = false,
    /**
     * The conversations of the unread stack whose faces the pill draws on its far side, as the
     * lock screen leaves them. Empty for cards and pop ups. See [IslandSnapshot.unreadStack].
     */
    val unread: List<IslandUnread> = emptyList(),
    /** The unread stack when it rides beside another activity: a tap on its faces opens it. */
    val unreadId: String? = null,
) {
    val key: String get() = "${family.name}:$id"

    /** A card or pop up with nothing under the camera row: drawn as a widened pill. */
    val isWing: Boolean get() = family != StageFamily.COMPACT && layout.body.isEmpty
}

/**
 * How many running activities are drawn nowhere: the ones the engine queued, plus the ones it
 * made visible but whose bubble did not fit on this display. The engine cannot know about the
 * second kind, so [IslandSnapshot.queuedCount] alone would leave them out of the "+N".
 */
internal fun undrawnActivities(snapshot: IslandSnapshot, placedBubbles: Int): Int =
    snapshot.queuedCount + (snapshot.bubbleIds.size - placedBubbles.coerceAtLeast(0)).coerceAtLeast(0)

/** The plan the layout was sized for: same content, same width, same text scale. */
private fun planFor(
    content: IslandContent,
    redacted: Boolean,
    mode: IslandPresentation,
    layout: IslandLayout,
    opened: Boolean = false,
    composing: Boolean = false,
): CardPlan = IslandCards.plan(
    content,
    mode,
    layout.body.width / layout.density,
    layout.fontScale,
    redacted,
    opened,
    // A wing has no body for a name to move into, so its own leading side never counts.
    headerWidthDp = if (layout.body.isEmpty) Float.MAX_VALUE else layout.leading.width / layout.density,
    headerValueWidthDp = if (layout.body.isEmpty) Float.MAX_VALUE else layout.trailing.width / layout.density,
    // The same measure the layout was sized with, see IslandLayouts.target.
    measure = PlatformTextWidth.at(layout.density),
    composing = composing,
    // The layout took the rows that fit the display, so its own height fits the same ones again.
    bodyRoomDp = if (layout.body.isEmpty) Float.MAX_VALUE else layout.body.height / layout.density,
)

/** Which of [content]'s buttons wait for their app. The empty set is shared, so most stages stay equal. */
private fun pendingOn(snapshot: IslandSnapshot, sourceId: String, content: IslandContent): Set<String> {
    if (snapshot.pendingActions.isEmpty()) return emptySet()
    return content.actions.mapNotNullTo(LinkedHashSet()) { action -> action.id.takeIf { snapshot.isPending(sourceId, it) } }
}

internal fun resolveStage(snapshot: IslandSnapshot, target: IslandLayout, locked: Boolean): Stage? {
    if (!target.visible || target.pill.isEmpty) return null
    if (target.isVertical) return slimStage(snapshot, target, locked)
    return when (snapshot.presentation) {
        IslandPresentation.IDLE -> null

        IslandPresentation.ALERT -> snapshot.alert?.let { alert ->
            val shown = snapshot.alertContent ?: alert.content
            val content = shown.forDisplay(locked)
            val redacted = locked && shown.sensitive
            val composing = snapshot.composing && !locked
            Stage(
                family = StageFamily.ALERT,
                id = alert.id,
                sourceId = alert.sourceId,
                content = content,
                redacted = redacted,
                layout = target,
                plan = planFor(content, redacted, snapshot.presentation, target, snapshot.alertOpened, composing),
                // A pop up for a running activity, such as a ringing call, shows that activity's buttons.
                pending = alert.sourceId?.let { pendingOn(snapshot, it, content) } ?: emptySet(),
                // On arrival only: pulled open it is being read already.
                announce = alert.announce && !snapshot.alertOpened,
                composing = composing,
            )
        }

        IslandPresentation.COMPACT, IslandPresentation.MULTIPLE, IslandPresentation.EXPANDED -> snapshot.selected?.let { source ->
            val compact = snapshot.presentation != IslandPresentation.EXPANDED
            val content = source.content.forDisplay(locked)
            val redacted = locked && source.content.sensitive
            val composing = snapshot.composing && !locked
            Stage(
                family = if (compact) StageFamily.COMPACT else StageFamily.EXPANDED,
                id = source.id,
                sourceId = source.id,
                content = content,
                redacted = redacted,
                layout = target,
                plan = if (compact) null else planFor(content, redacted, snapshot.presentation, target, composing = composing),
                // With at least one bubble placed, the last bubble wears the count instead.
                uncounted = if (compact && target.bubbles.isEmpty()) undrawnActivities(snapshot, 0) else 0,
                pending = if (compact) emptySet() else pendingOn(snapshot, source.id, content),
                stale = source.lifecycle == IslandLifecycle.STALE,
                unread = if (compact) snapshot.unreadStack?.content?.forDisplay(locked)?.unread.orEmpty() else emptyList(),
                unreadId = snapshot.unreadId.takeIf { compact },
                composing = composing,
            )
        }
    }
}

/**
 * What the slim upright capsule shows. It has one size, so everything is a compact stage: the
 * selected activity, or for as long as a pop up lasts, what the pop up is about. Its icon takes
 * the capsule for that time and the capsule pulses once; a tap opens the app behind it. No
 * plan, no buttons and no count: the capsule holds an icon and a ring or a dot, nothing else.
 */
private fun slimStage(snapshot: IslandSnapshot, target: IslandLayout, locked: Boolean): Stage? {
    val alert = snapshot.alert?.takeIf { snapshot.presentation == IslandPresentation.ALERT }
    if (alert != null) {
        val shown = snapshot.alertContent ?: alert.content
        return Stage(
            family = StageFamily.COMPACT,
            id = alert.id,
            sourceId = alert.sourceId,
            content = shown.forDisplay(locked),
            redacted = locked && shown.sensitive,
            layout = target,
        )
    }
    // The glance is a card, and the capsule has no card to show.
    if (snapshot.presentation == IslandPresentation.IDLE || snapshot.restCardOpen) return null
    val source = snapshot.selected ?: return null
    return Stage(
        family = StageFamily.COMPACT,
        id = source.id,
        sourceId = source.id,
        content = source.content.forDisplay(locked),
        redacted = locked && source.content.sensitive,
        layout = target,
        stale = source.lifecycle == IslandLifecycle.STALE,
    )
}

/** How much of its ink an activity keeps once its app has stopped updating it. */
internal const val STALE_ALPHA = 0.5f

/** How much of its ink the pill keeps on a still Island, so it reads as quiet. */
internal const val STILL_ALPHA = 0.8f

/** What a screen reader says about an activity whose app stopped updating it. Never drawn. */
internal const val STALE_DESCRIPTION = "No update for a while"

/**
 * The state a screen reader announces for [stage]: which size it is in and, for an activity
 * that stopped updating, that it did. The dimming says the same to the eye.
 */
internal fun stageDescription(stage: Stage): String {
    val size = when (stage.family) {
        StageFamily.COMPACT -> "Compact"
        StageFamily.EXPANDED -> "Expanded"
        StageFamily.ALERT -> "Pop up"
    }
    return if (stage.stale) "$size, $STALE_DESCRIPTION" else size
}

/**
 * What a screen reader says the Island is showing: the words that are drawn, in reading order,
 * each said once. A card or pop up is read from its plan, so the value beside the camera is
 * part of it ("Charging, 54%") and a locked private one is only who it is from ("Messages,
 * 1 new"): [Stage.content] and [Stage.plan] are already what may be drawn. A pill draws almost
 * no words, so it is read as its activity's title and subtitle with the value it shows.
 * A running clock is left out everywhere: it would be out of date as soon as it was said.
 */
internal fun stageLabel(stage: Stage): String {
    val content = stage.content
    val plan = stage.plan
    val parts = if (plan != null) {
        val battery = spoken(content.accessory).takeIf { plan.rows.any { it.kind == CardRowKind.BATTERY } }
        // A picture says what it is to the eye only, so a plan that names nothing says the title first.
        val name = plan.label.ifBlank { content.title.takeIf { plan.title == null }.orEmpty() }
        listOf(name, plan.note, spoken(plan.value), plan.title, plan.text, battery) +
            plan.glance?.let(::spoken).orEmpty()
    } else {
        listOf(content.title, content.subtitle, spoken(content.accessory), stage.unread.takeIf { it.isNotEmpty() }?.let { unreadSpoken(it.size) })
    }
    val said = ArrayList<String>(parts.size)
    for (part in parts) {
        val words = part?.trim().orEmpty()
        if (words.isNotEmpty() && said.none { it.equals(words, ignoreCase = true) }) said += words
    }
    return if (said.isEmpty()) content.title.trim() else said.joinToString(", ")
}

/** What the glance says under its date. The switches of the status card say their own. */
private fun spoken(glance: IslandGlance): List<String> {
    val status = glance.status ?: return glance.batteries.map(::spoken)
    return listOfNotNull(status.alarm?.let { "Alarm $it" }) + glance.lines.map { listOfNotNull(it.name, it.detail).joinToString(" ") }
}

/** One of the glance's batteries, as in "Phone 82%" or "Headphones 18%, low". */
private fun spoken(battery: IslandGlance.Battery): String {
    val device = when (battery.device) {
        IslandGlance.Device.PHONE -> "Phone"
        IslandGlance.Device.HEADPHONES -> "Headphones"
    }
    return "$device ${battery.percent}%" + if (battery.low) ", low" else ""
}

/** The words of a value that stands still, a battery's level among them. Clocks, rings and glyphs have none worth saying. */
private fun spoken(value: IslandAccessory): String? = when (value) {
    is IslandAccessory.Label -> value.text
    is IslandAccessory.Frozen -> value.text
    is IslandAccessory.Battery -> IslandCards.percentLabel(value.fraction)
    else -> null
}
