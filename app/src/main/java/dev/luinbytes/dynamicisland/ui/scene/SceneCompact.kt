package dev.luinbytes.dynamicisland.ui.scene

import android.os.Build
import dev.luinbytes.dynamicisland.core.IslandLifecycle
import androidx.compose.ui.draw.alpha
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandProgress
import dev.luinbytes.dynamicisland.core.IslandSnapshot
import dev.luinbytes.dynamicisland.core.forDisplay
import dev.luinbytes.dynamicisland.geometry.IslandCards
import dev.luinbytes.dynamicisland.geometry.IslandLayout
import dev.luinbytes.dynamicisland.geometry.IslandSizing
import dev.luinbytes.dynamicisland.geometry.RectPx
import kotlin.math.max

/** The icon that stands for an activity when there is only room for one small thing. */
@Composable
internal fun CompactIcon(content: IslandContent, accent: Color, size: androidx.compose.ui.unit.Dp) {
    val artwork = content.artwork
    if (artwork != null) {
        BitmapImage(artwork, size, RoundedCornerShape(size * 0.28f), accent)
    } else {
        IslandIconView(content.icon, accent, size)
    }
}

/**
 * Where content sits in a region beside the camera: against the camera, so the black between
 * them is always the same, and any spare width ends up at the round end of the pill. Without a
 * camera beside it, content keeps to the outer ends.
 */
private fun hug(region: RectPx, layout: IslandLayout, leading: Boolean): Alignment {
    val sensor = layout.sensor
    val beside = sensor != null && region.top < sensor.bottom && region.bottom > sensor.top
    return when {
        !beside -> if (leading) Alignment.CenterStart else Alignment.CenterEnd
        region.centerX < sensor!!.centerX -> Alignment.CenterEnd
        else -> Alignment.CenterStart
    }
}

/**
 * Icon on one side of the camera, live detail on the other, and after it the faces of the
 * unread stack where there is one. Riding beside another activity, a tap on the faces is
 * [onUnreadTap]; in the stack's own pill they are part of the pill.
 */
@Composable
internal fun CompactContent(stage: Stage, origin: Offset, onUnreadTap: (String) -> Unit = {}) {
    val content = stage.content
    val layout = stage.layout
    val accent = Color(content.accent)
    val still = LocalMotion.current.still
    val label = IslandSizing.pillLabel(layout.mode, content)
    val icon = @Composable {
        Box {
            CompactIcon(content, accent, IslandSizing.ICON_DP.dp)
            // No bubble fits beside the pill on this display, so the pill says how many
            // other activities are running.
            if (stage.uncounted > 0) CountBadge(stage.uncounted, Modifier.align(Alignment.BottomEnd), small = true)
        }
    }
    // An activity that stopped updating is dimmed. Nothing is written about it: it may just be slow.
    Box(Modifier.fillMaxSize().resting(stage.stale, still)) {
        if (label == null) {
            FitBox(Modifier.placeAt(layout.leading, origin), hug(layout.leading, layout, leading = true)) { icon() }
        } else {
            // As in a wing: a name that is too long is cut short, never shrunk.
            Box(Modifier.placeAt(layout.leading, origin), contentAlignment = hug(layout.leading, layout, leading = true)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    icon()
                    Spacer(Modifier.width(IslandSizing.WING_ICON_GAP_DP.dp))
                    FadingText(label, SceneType.Compact, Modifier.weight(1f, fill = false))
                }
            }
        }
        val reading = content.accessory != IslandAccessory.None
        if ((reading || stage.unread.isNotEmpty()) && !layout.trailing.isEmpty) {
            FitBox(Modifier.placeAt(layout.trailing, origin), hug(layout.trailing, layout, leading = false)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (reading) AccessoryView(content.accessory, accent, still = still)
                    if (stage.unread.isNotEmpty()) {
                        if (reading) Spacer(Modifier.width(IslandSizing.FACES_GAP_DP.dp))
                        val riding = stage.unreadId
                        UnreadFaces(
                            stage.unread,
                            // The stack's own pill leads with a logo already, which is enough for one app.
                            logos = riding != null || !fromOneApp(stage.unread),
                            modifier = if (riding == null) {
                                Modifier
                            } else {
                                Modifier.clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    role = Role.Button,
                                    onClickLabel = "Show",
                                ) { onUnreadTap(riding) }.semantics { contentDescription = unreadSpoken(stage.unread.size) }
                            },
                        )
                    }
                }
            }
        }
    }
}

/**
 * Dims what a pill, a capsule or a bubble holds: by [STALE_ALPHA] once its app stopped updating
 * it, and by [STILL_ALPHA] on a still Island. Adds no layer where nothing is dimmed.
 */
private fun Modifier.resting(stale: Boolean, still: Boolean): Modifier {
    val ink = (if (stale) STALE_ALPHA else 1f) * (if (still) STILL_ALPHA else 1f)
    return if (ink < 1f) alpha(ink) else this
}

/** The ring in the slim capsule, across. */
internal const val SLIM_RING_DP = 16f

/** The dot that stands in the slim capsule where there is no amount to show, across. */
internal const val SLIM_DOT_DP = 6f

/**
 * What the slot under the camera of the slim capsule shows as a ring: an activity's own ring,
 * a countdown between two known moments, or a known share of something. Null for everything
 * else, which gets the dot: there is no room for a word, a clock or dancing bars.
 */
internal fun slimRing(content: IslandContent): IslandProgress? {
    (content.accessory as? IslandAccessory.Ring)?.let { return it.progress }
    (content.accessory as? IslandAccessory.Battery)?.let { return IslandProgress.Fraction(it.fraction) }
    return when (val progress = content.progress) {
        is IslandProgress.Timed, is IslandProgress.Fraction -> progress
        else -> null
    }
}

/**
 * The slim upright capsule beside a side camera: the icon in the slot above the camera and a
 * ring or a dot in the slot below it. Two things and no more, each centred on the camera's own
 * line, so the capsule reads as one piece with the hole.
 */
@Composable
internal fun SlimContent(stage: Stage, origin: Offset) {
    val content = stage.content
    val layout = stage.layout
    val accent = Color(content.accent)
    val still = LocalMotion.current.still
    Box(Modifier.fillMaxSize().resting(stage.stale, still)) {
        FitBox(Modifier.placeAt(layout.leading, origin), Alignment.Center) {
            CompactIcon(content, accent, IslandSizing.ICON_DP.dp)
        }
        Box(Modifier.placeAt(layout.trailing, origin).testTag(SLIM_MARK_TAG), contentAlignment = Alignment.Center) {
            val ring = slimRing(content)
            if (ring != null) {
                val battery = content.accessory as? IslandAccessory.Battery
                ProgressRing(ring, battery?.let { batteryTint(it, accent) } ?: accent, SLIM_RING_DP.dp, stroke = 2.dp, still = still)
            } else {
                Box(Modifier.size(SLIM_DOT_DP.dp).background(accent, CircleShape))
            }
        }
    }
}

/** Finds the ring or dot of the slim capsule in a test. */
internal const val SLIM_MARK_TAG = "slim-mark"

/**
 * A pop up or card with one thing to say: the pill widens at row height, with what happened on
 * one side of the camera and the detail on the other. Nothing drops below the camera. The song
 * peek has the cover on the near side and the title over the artist on the far side, and a
 * glance at a picture the picture, upright, with what happened to it on the far side.
 */
@Composable
internal fun WingContent(stage: Stage, origin: Offset, onAction: (String) -> Unit = {}) {
    val plan = stage.plan ?: return
    val layout = stage.layout
    val accent = Color(stage.content.accent)
    Box(Modifier.fillMaxSize()) {
        // Not a FitBox: a name that is too long is cut short, never shrunk.
        Box(Modifier.placeAt(layout.leading, origin), contentAlignment = hug(layout.leading, layout, leading = true)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val picture = (plan.icon as? IslandIcon.Image)?.takeIf { IslandCards.pictured(stage.content) }
                if (picture != null) {
                    BitmapImage(picture.bitmap, IslandSizing.ICON_DP.dp, RoundedCornerShape(4.dp), accent, aspect = IslandCards.PICTURE_ASPECT)
                } else {
                    IslandIconView(plan.icon, accent, IslandSizing.ICON_DP.dp)
                }
                if (plan.label.isNotBlank()) {
                    Spacer(Modifier.width(IslandSizing.WING_ICON_GAP_DP.dp))
                    FadingText(plan.label, SceneType.Compact, Modifier.weight(1f, fill = false))
                }
            }
        }
        val chip = plan.chip
        val title = plan.title
        if (title != null && !layout.trailing.isEmpty) {
            // Cut short, never shrunk, like the name of any other wing.
            Box(Modifier.placeAt(layout.trailing, origin), contentAlignment = hug(layout.trailing, layout, leading = false)) {
                Column {
                    FadingText(title, SceneType.PeekTitle, minKept = MIN_TITLE_KEPT)
                    plan.text?.let { FadingText(it, SceneType.PeekText) }
                }
            }
        } else if (chip != null && !layout.trailing.isEmpty) {
            // The button takes the whole height of its row for the finger, not just the content
            // band, and a little more where the row is shorter than a finger needs.
            val row = IslandCards.chipRowPx(layout)
            val touch = max(row, IslandCards.CHIP_TOUCH_DP * layout.density)
            val slot = layout.trailing.let { RectPx(it.left, it.centerY - touch / 2f, it.right, it.centerY + touch / 2f) }
            FitBox(Modifier.placeAt(slot, origin), hug(layout.trailing, layout, leading = false)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (plan.value != IslandAccessory.None) {
                        AccessoryView(plan.value, accent)
                        Spacer(Modifier.width(IslandCards.CHIP_GAP_DP.dp))
                    }
                    WingChip(chip, (row / layout.density).dp, (touch / layout.density).dp, pending = chip.id in stage.pending) { onAction(chip.id) }
                }
            }
        } else if (plan.value != IslandAccessory.None && !layout.trailing.isEmpty) {
            FitBox(Modifier.placeAt(layout.trailing, origin), hug(layout.trailing, layout, leading = false)) {
                AccessoryView(plan.value, accent)
            }
        }
    }
}

private class BubbleData(
    val rect: RectPx,
    val sourceId: String,
    val content: IslandContent,
    val label: String,
    val badge: Int,
    val stale: Boolean = false,
    /** What a widened bubble spells out beside its icon, or null for a circle. */
    val reading: IslandAccessory? = null,
)

/**
 * What a bubble that was given the room spells out beside its icon: a clock or a short label.
 * Anything else, and any bubble that stayed round, shows its icon alone.
 */
internal fun bubbleReading(accessory: IslandAccessory, rect: RectPx, density: Float): IslandAccessory? {
    if (rect.width <= rect.height + density) return null
    return when (accessory) {
        is IslandAccessory.Countdown, is IslandAccessory.Stopwatch, is IslandAccessory.Label -> accessory
        else -> null
    }
}

/** The other visible activities, detached beside the body: circles, and at most one capsule. */
@Composable
internal fun BubbleLayer(
    snapshot: IslandSnapshot,
    target: IslandLayout,
    origin: Offset,
    showing: Boolean,
    locked: Boolean,
    body: BodyMotion,
    /** Where the body is going, which may be a card that covers the bubbles. */
    goal: IslandLayout,
    liquid: LiquidBody?,
    onBubbleTap: (String) -> Unit,
) {
    val ids = snapshot.bubbleIds
    // Slots, not IDs, are the stable thing here: an activity moving to another slot slides there.
    repeat(2) { slot ->
        val rect = if (showing) target.bubbles.getOrNull(slot) else null
        val source = ids.getOrNull(slot)?.let(snapshot.sourcesById::get)
        val placed = minOf(ids.size, target.bubbles.size)
        val isLast = slot == placed - 1
        val data = if (rect != null && source != null && !rect.isEmpty) {
            // Redacted first: a private activity on a locked phone has no reading left to show.
            val content = source.content.forDisplay(locked)
            BubbleData(
                rect = rect,
                sourceId = source.id,
                content = content,
                label = content.title,
                badge = if (isLast) undrawnActivities(snapshot, placed) else 0,
                stale = source.lifecycle == IslandLifecycle.STALE,
                reading = bubbleReading(content.accessory, rect, target.density),
            )
        } else {
            null
        }
        Bubble(data, origin, target.pill.centerX, body, goal, liquid, onBubbleTap)
    }
}

/** A black stadium with its hairline kept inside it. */
internal fun DrawScope.capsule(keyline: Float) {
    drawRoundRect(Color.Black, cornerRadius = CornerRadius(size.height / 2f))
    drawRoundRect(
        SceneColors.Keyline,
        topLeft = Offset(keyline / 2f, keyline / 2f),
        size = Size(size.width - keyline, size.height - keyline),
        cornerRadius = CornerRadius((size.height - keyline) / 2f),
        style = Stroke(keyline),
    )
}

@Composable
private fun Bubble(
    data: BubbleData?,
    origin: Offset,
    pillCenterX: Float,
    body: BodyMotion,
    goal: IslandLayout,
    liquid: LiquidBody?,
    onTap: (String) -> Unit,
) {
    // Keep the last thing shown so the shape can still be drawn while it goes.
    val held = remember { arrayOfNulls<BubbleData>(1) }
    if (data != null) held[0] = data
    val motion = besideMotion(data?.rect, body, goal)
    val shown = held[0]
    if (motion == null || shown == null) return
    val reduceMotion = LocalMotion.current.calm
    val still = LocalMotion.current.still
    val currentData by rememberUpdatedState(shown)
    val currentOnTap by rememberUpdatedState(onTap)
    val accent = Color(shown.content.accent)
    // The round part of the bubble: all of a circle, and the ends of a capsule.
    val sizeDp = with(LocalDensity.current) { shown.rect.height.toDp() }
    val interaction = remember { MutableInteractionSource() }
    val answers = if (data == null) {
        Modifier
    } else {
        Modifier
            .clickable(interaction, indication = null, role = Role.Button, onClickLabel = "Show") { currentOnTap(currentData.sourceId) }
            .semantics {
                contentDescription = currentData.label
                if (currentData.stale) stateDescription = STALE_DESCRIPTION
            }
    }
    Beside(motion, pillCenterX, origin, liquid, answers) {
        // Only what is in the bubble dims on a still Island: its black stays as solid as the body's.
        Box(Modifier.fillMaxSize().resting(stale = false, still = still), contentAlignment = Alignment.Center) {
            val reading = shown.reading
            if (reading != null) {
                BubbleReading(shown, reading, accent, reduceMotion, still)
            } else {
                BubbleGlyph(shown, accent, sizeDp, still)
            }
        }
    }
}

/** Test tag of the layer that draws a bubble joined to the body, there only while one is on its way. */
internal const val LIQUID_JOINT_TAG = "liquid-joint"

/**
 * The neck between the body and a bubble that is arriving or leaving, over both of them. It
 * takes no touches and is gone the moment the bubble is free. See [LiquidMerge].
 */
@Composable
internal fun LiquidJoint(liquid: LiquidBody, bubble: BesideMotion, pillCenterX: Float, origin: Offset) {
    val density = LocalDensity.current.density
    val paint = remember { arrayOfNulls<Any>(1) }
    Box(
        Modifier
            .fillMaxSize()
            .testTag(LIQUID_JOINT_TAG)
            .drawBehind {
                if (Build.VERSION.SDK_INT < LiquidMerge.MIN_SDK || LiquidMerge.broken) return@drawBehind
                val body = liquid.shape()
                val presence = liquid.presence().coerceIn(0f, 1f)
                // A body that hangs from the display edge has a square top the joint is not made for.
                if (presence <= 0.01f || body.topRadius <= 0.5f) return@drawBehind
                val s = bubble.scale
                val drop = LiquidMerge.scaled(bubble.rect, s, pillCenterX)
                if (drop.isEmpty) return@drawBehind
                if (!LiquidMerge.beside(body.rect, drop, density)) return@drawBehind
                val gap = max(0f, max(drop.left - body.rect.right, body.rect.left - drop.right))
                // Only a body that is a pill, or nearly one again, has a side for a drop to come out of.
                val pillLike = LiquidMerge.pillLike(body.rect.height, bubble.rest.height)
                if (pillLike <= 0.01f) return@drawBehind
                try {
                    val shader = paint[0] as? LiquidMergePaint ?: LiquidMergePaint().also { paint[0] = it }
                    shader.draw(
                        canvas = drawContext.canvas.nativeCanvas,
                        origin = origin,
                        pill = body,
                        bubble = drop,
                        reach = LiquidMerge.reachPx(s, gap, density),
                        hairline = 1.dp.toPx(),
                        strength = LiquidMerge.strength(s) * presence * pillLike,
                        line = SceneColors.Keyline,
                    )
                } catch (e: RuntimeException) {
                    LiquidMerge.failed(e.javaClass.simpleName)
                }
            },
    )
}

/** The inside of a round bubble: the icon, the ring around it where there is an amount, and the count. */
@Composable
private fun BoxScope.BubbleGlyph(shown: BubbleData, accent: Color, sizeDp: Dp, still: Boolean) {
    // A ring only where there is an amount to show. Music gets the glyph and the hairline.
    val progress = shown.content.progress
    val badge = bubbleBadge(shown.badge, sizeDp.value)
    if (bubbleHasRing(progress, badge, shown.stale)) {
        progress!!
        val track = SceneColors.Ink.copy(alpha = 0.12f)
        if (badge == BubbleBadge.CORNER) {
            // The ring opens where the badge sits, so the badge never hides how far it has got.
            ProgressRing(progress, accent, sizeDp - 6.dp, stroke = 2.dp, track = track, startAngle = BadgeGapEnd, sweep = 360f - BadgeGap, still = still)
        } else {
            ProgressRing(progress, accent, sizeDp - 6.dp, stroke = 2.dp, track = track, still = still)
        }
    }
    if (badge == BubbleBadge.CONTENT) {
        // Too small for a glyph and a badge: the count is what the bubble has to say.
        SceneText("+${shown.badge.coerceAtMost(99)}", SceneType.style(12.sp, FontWeight.Medium, lineHeight = 16.sp))
    } else {
        Box(if (shown.stale) Modifier.alpha(STALE_ALPHA) else Modifier) {
            CompactIcon(shown.content, accent, if (shown.content.artwork != null) sizeDp * 0.5f else IslandSizing.BUBBLE_ICON_DP.dp)
        }
        // Inside the circle's own box, so it never hangs below the row or into the pill.
        if (badge == BubbleBadge.CORNER) CountBadge(shown.badge, Modifier.align(Alignment.BottomEnd))
    }
}

/**
 * The inside of a capsule: the icon and, beside it, the clock or the few letters that say what
 * the activity is doing. The reading replaces the ring a circle would draw, because a countdown
 * already says how far along it is. Plain digits that simply change: a second pair of rolling
 * figures beside the pill's own would make the row restless. On a still Island the clock reads
 * to the minute, as the pill's does.
 */
@Composable
private fun BubbleReading(data: BubbleData, reading: IslandAccessory, accent: Color, reduceMotion: Boolean, still: Boolean) {
    val fade = remember { Animatable(0f) }
    LaunchedEffect(Unit) { fade.animateTo(1f, tween(if (reduceMotion) 160 else 220)) }
    // Shrinks to fit while the capsule is still opening, and whenever a reading outgrows its room.
    FitBox(
        Modifier
            .fillMaxSize()
            .padding(horizontal = IslandSizing.END_PAD_DP.dp)
            .alpha(if (data.stale) STALE_ALPHA * fade.value else fade.value),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CompactIcon(data.content, accent, IslandSizing.BUBBLE_ICON_DP.dp)
            Spacer(Modifier.width(IslandSizing.BUBBLE_TEXT_GAP_DP.dp))
            val style = SceneType.Compact.copy(color = accent)
            when (reading) {
                is IslandAccessory.Countdown -> if (still) {
                    SceneText(rememberMinutesLeft(reading.endElapsedRealtime).value, style)
                } else {
                    val seconds by rememberCountdownSeconds(reading.endElapsedRealtime)
                    SceneText(formatClock(seconds), style)
                }
                is IslandAccessory.Stopwatch -> if (still) {
                    SceneText(rememberMinutesSince(reading.startElapsedRealtime).value, style)
                } else {
                    val seconds by rememberStopwatchSeconds(reading.startElapsedRealtime)
                    SceneText(formatClock(seconds), style)
                }
                is IslandAccessory.Label -> SceneText(reading.text, style)
                else -> Unit
            }
        }
    }
}

/** How a bubble says that more activities are running than are drawn. */
internal enum class BubbleBadge {
    /** Nothing more is running. */
    NONE,

    /** A small "+N" over the bottom corner of the bubble, beside its glyph. */
    CORNER,

    /** The "+N" is all the bubble shows: it is too small to carry a glyph as well. */
    CONTENT,
}

/** A bubble narrower than this has no room for its glyph and a badge that does not cover it. */
internal const val BUBBLE_BADGE_MIN_DP = 34f

internal fun bubbleBadge(count: Int, sizeDp: Float): BubbleBadge = when {
    count <= 0 -> BubbleBadge.NONE
    sizeDp < BUBBLE_BADGE_MIN_DP -> BubbleBadge.CONTENT
    else -> BubbleBadge.CORNER
}

/**
 * Whether a bubble draws a progress ring. One that shows a count never does: a ring around a
 * number reads as the progress of the number. Neither does an activity that stopped updating:
 * a ring would state an amount nobody vouches for any more.
 */
internal fun bubbleHasRing(progress: IslandProgress?, badge: BubbleBadge, stale: Boolean = false): Boolean =
    !stale && badge != BubbleBadge.CONTENT && (progress is IslandProgress.Fraction || progress is IslandProgress.Timed)

/** The part of a bubble's ring that is left open for the badge in its bottom corner, in degrees. */
private const val BadgeGap = 104f

/** Where that opening ends and the ring starts, clockwise from three o'clock: just past six. */
private const val BadgeGapEnd = 45f + BadgeGap / 2f

/** "+N": how many more activities are running than are drawn. */
@Composable
private fun CountBadge(count: Int, modifier: Modifier = Modifier, small: Boolean = false) {
    val height = if (small) 12.dp else 13.dp
    // A black edge of its own keeps it apart from the ring it sits on.
    val edge = if (small) 0.dp else 1.5.dp
    Box(
        modifier = modifier
            .background(Color.Black, CircleShape)
            .padding(edge)
            .defaultMinSize(minWidth = height)
            .height(height)
            .background(LocalSceneTones.current.containerPressed, CircleShape)
            .padding(horizontal = if (small) 2.dp else 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        SceneText(
            "+${count.coerceAtMost(99)}",
            if (small) {
                SceneType.style(8.sp, FontWeight.Bold, lineHeight = 10.sp)
            } else {
                SceneType.style(9.sp, FontWeight.Bold, lineHeight = 11.sp)
            },
        )
    }
}
