package dev.luinbytes.dynamicisland.ui.app

import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import dev.luinbytes.dynamicisland.core.SystemMotion
import dev.luinbytes.dynamicisland.core.frameSettings
import dev.luinbytes.dynamicisland.core.IslandInteractor
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSnapshot
import dev.luinbytes.dynamicisland.core.IslandSwipe
import dev.luinbytes.dynamicisland.geometry.CutoutInfo
import dev.luinbytes.dynamicisland.geometry.CutoutKind
import dev.luinbytes.dynamicisland.geometry.CutoutSide
import dev.luinbytes.dynamicisland.geometry.DisplaySpec
import dev.luinbytes.dynamicisland.geometry.IslandGeometry
import dev.luinbytes.dynamicisland.geometry.IslandLayouts
import dev.luinbytes.dynamicisland.geometry.IslandReach
import dev.luinbytes.dynamicisland.geometry.RectPx
import dev.luinbytes.dynamicisland.ui.scene.IslandScene
import dev.luinbytes.dynamicisland.ui.scene.IslandSceneActions
import java.util.Date
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Gestures in a preview of the real Island do exactly what they do on the real Island. */
private object LiveActions : IslandSceneActions {
    override fun onTap() = IslandInteractor.tap()
    override fun onClockTap() = IslandInteractor.tapClock()
    override fun onStatusTap() = IslandInteractor.tapStatus()
    override fun onLongPress() = IslandInteractor.longPress()
    override fun onBubbleTap(sourceId: String) = IslandInteractor.tapBubble(sourceId)
    override fun onSwipe(direction: IslandSwipe) = IslandInteractor.swipe(direction)
    override fun onAction(sourceId: String, actionId: String) {
        IslandInteractor.action(sourceId, actionId)
    }

    override fun onSeek(sourceId: String, positionMs: Long) {
        IslandInteractor.seek(sourceId, positionMs)
    }

    override fun onLevel(sourceId: String, value: Int) {
        IslandInteractor.level(sourceId, value)
    }

    override fun onHold(sourceId: String, actionId: String) {
        IslandInteractor.hold(sourceId, actionId)
    }

    override fun onSlider(sourceId: String, sliderId: String, value: Int) {
        IslandInteractor.slide(sourceId, sliderId, value)
    }

    override fun onReply(sourceId: String, actionId: String, text: String, fromChoice: Boolean) {
        IslandInteractor.reply(sourceId, actionId, text, fromChoice)
    }

    override fun onReplyTyping(hasText: Boolean) = IslandInteractor.typing(hasText)
    override fun onReplyClose() {
        IslandInteractor.endReply("close button")
    }

    override fun onOpen() {
        IslandInteractor.open()
    }

    override fun onInteraction(touching: Boolean) = IslandInteractor.touch(touching)
    override fun onOutside() = IslandInteractor.touchBeside()
    override fun onDragCommit() = IslandInteractor.dragTick()
}

/** Sample previews must never reach the engine: their IDs belong to nothing. */
private object InertActions : IslandSceneActions {
    override fun onTap() = Unit
    override fun onLongPress() = Unit
    override fun onBubbleTap(sourceId: String) = Unit
    override fun onSwipe(direction: IslandSwipe) = true
    override fun onAction(sourceId: String, actionId: String) = Unit
    override fun onSeek(sourceId: String, positionMs: Long) = Unit
}

/** How much of the display, from the top, the preview shows: enough for the tallest card. */
private fun regionHeightPx(display: DisplaySpec): Int =
    max(display.heightPx * 0.28f, display.dp(290f)).roundToInt().coerceAtMost(display.heightPx)

/** Plain words for a classified cutout. */
fun describeCutout(info: CutoutInfo): String = when (info.kind) {
    CutoutKind.NONE -> "No camera cutout"
    CutoutKind.CENTER_HOLE -> "Punch hole in the centre"
    CutoutKind.CENTER_PILL -> "Pill cutout in the centre"
    CutoutKind.NOTCH -> "Notch"
    CutoutKind.WIDE_NOTCH -> "Wide notch"
    CutoutKind.CORNER_HOLE -> when (info.side) {
        CutoutSide.LEFT -> "Camera in the left corner"
        CutoutSide.RIGHT -> "Camera in the right corner"
        CutoutSide.CENTER -> "Punch hole"
    }
}

/**
 * The top of a phone with the Island on it.
 *
 * The scene works in the display's own pixels, so the phone is laid out at its real size, in its
 * own density, and the whole thing is scaled down to fit. That keeps the preview exact for any
 * [display], including presets that are nothing like the phone in the user's hand.
 *
 * @param interactive only for the real engine snapshot; gestures then drive the real Island.
 */
@Composable
fun PhonePreview(
    display: DisplaySpec,
    snapshot: IslandSnapshot,
    settings: IslandSettings,
    modifier: Modifier = Modifier,
    interactive: Boolean = false,
    /** Draws the Island as it looks on a locked phone, with private content left out. */
    locked: Boolean = false,
) {
    val cutout = remember(display) { IslandGeometry.classify(display) }
    // As the real Island draws it: as calm as the phone asks for, the layout included.
    val drawn = frameSettings(settings, SystemMotion.reduced, SystemMotion.powerSave)
    val target = remember(snapshot, display, drawn, locked) { IslandLayouts.target(snapshot, display, drawn, locked) }
    val home = remember(display, settings) { IslandLayouts.home(display, settings) }
    // Only the live Island can be dragged anywhere: a sample has nothing behind it to open.
    val reach = remember(snapshot, display, drawn, locked, interactive) {
        if (interactive) IslandLayouts.reach(snapshot, display, drawn, locked) else IslandReach.None
    }
    val regionPx = regionHeightPx(display)
    val hostDensity = LocalDensity.current
    val label = "Preview of the Island on ${display.name.ifBlank { "this phone" }}. ${describeCutout(cutout)}."

    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        val width = min(maxWidth, 440.dp)
        val scale = with(hostDensity) { width.toPx() } / display.widthPx
        val height = with(hostDensity) { (regionPx * scale).toDp() }
        val shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)

        Box(
            Modifier
                .size(width, height)
                .clip(shape)
                // The phone carries on below the frame, so it dissolves into the page instead of ending.
                .drawWithContent {
                    drawContent()
                    drawRect(
                        Brush.verticalGradient(
                            0f to Color.Transparent,
                            0.72f to Color.Transparent,
                            1f to Ink.Black,
                        ),
                    )
                }
                .background(Ink.Surface)
                .border(1.dp, Ink.Line, shape)
                .then(
                    if (interactive) {
                        Modifier.semantics { contentDescription = label }
                    } else {
                        Modifier.clearAndSetSemantics { contentDescription = label }
                    },
                ),
        ) {
            CompositionLocalProvider(LocalDensity provides Density(display.density, hostDensity.fontScale)) {
                Box(
                    Modifier
                        .layout { measurable, _ ->
                            val placeable = measurable.measure(Constraints.fixed(display.widthPx, regionPx))
                            layout((display.widthPx * scale).roundToInt(), (regionPx * scale).roundToInt()) {
                                placeable.place(0, 0)
                            }
                        }
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            transformOrigin = TransformOrigin(0f, 0f)
                        },
                ) {
                    Canvas(Modifier.fillMaxSize()) {
                        drawRect(Brush.linearGradient(Ink.Dusk, Offset.Zero, Offset(size.width * 0.55f, size.height * 1.15f)))
                        drawStatusIcons(display, cutout)
                        drawCutout(display, cutout)
                        // A phone on its side with the slim capsule: the camera it stands around.
                        if (target.isVertical) {
                            IslandGeometry.sideCutout(display)?.let {
                                drawCutout(display, CutoutInfo(CutoutKind.CENTER_HOLE, it.side, it.sensor, attachedToTop = false))
                            }
                        }
                    }
                    StatusClock(display, cutout)
                    IslandScene(
                        snapshot = snapshot,
                        target = target,
                        home = home,
                        settings = drawn,
                        origin = Offset.Zero,
                        locked = locked,
                        actions = if (interactive) LiveActions else InertActions,
                        modifier = Modifier.fillMaxSize(),
                        reach = reach,
                    )
                }
            }
        }
    }
}

/**
 * A piece of the camera edge of a phone turned sideways, with the slim capsule on it. [display]
 * is the phone as it is on its side. Drawn at the phone's real size and scaled down, like
 * [PhonePreview], and never interactive: it only shows where the capsule sits and what it holds.
 */
@Composable
fun SidewaysPreview(
    display: DisplaySpec,
    snapshot: IslandSnapshot,
    settings: IslandSettings,
    modifier: Modifier = Modifier,
) {
    val hole = remember(display) { IslandGeometry.sideCutout(display) }
    val drawn = frameSettings(settings, SystemMotion.reduced, SystemMotion.powerSave)
    val target = remember(snapshot, display, drawn) { IslandLayouts.target(snapshot, display, drawn) }
    val home = remember(display, settings) { IslandLayouts.home(display, settings) }
    val hostDensity = LocalDensity.current
    // A square piece of the camera edge around the hole, large enough to read the capsule.
    val regionPx = (display.heightPx * SIDEWAYS_SHARE).roundToInt().coerceAtMost(display.widthPx)
    val onRight = hole?.side == CutoutSide.RIGHT
    val leftPx = if (onRight) display.widthPx - regionPx else 0
    val topPx = ((hole?.sensor?.centerY ?: display.heightPx / 2f) - regionPx / 2f)
        .roundToInt().coerceIn(0, (display.heightPx - regionPx).coerceAtLeast(0))

    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        val side = min(maxWidth, 220.dp)
        val scale = with(hostDensity) { side.toPx() } / regionPx
        val shape = RoundedCornerShape(20.dp)
        Box(
            Modifier
                .size(side, side)
                .clip(shape)
                // The phone carries on past the frame on three sides, so it dissolves into the page there.
                .drawWithContent {
                    drawContent()
                    val inward = if (onRight) listOf(Ink.Black, Color.Transparent, Color.Transparent) else listOf(Color.Transparent, Color.Transparent, Ink.Black)
                    drawRect(Brush.horizontalGradient(0f to inward[0], (if (onRight) 0.4f else 0.6f) to inward[1], 1f to inward[2]))
                    drawRect(Brush.verticalGradient(0f to Ink.Black, 0.22f to Color.Transparent, 0.78f to Color.Transparent, 1f to Ink.Black))
                }
                .background(Ink.Surface)
                .border(1.dp, Ink.Line, shape)
                .clearAndSetSemantics { contentDescription = "Preview of the slim Island beside the camera, with this phone turned sideways." },
        ) {
            CompositionLocalProvider(LocalDensity provides Density(display.density, hostDensity.fontScale)) {
                Box(
                    Modifier
                        .layout { measurable, _ ->
                            val placeable = measurable.measure(Constraints.fixed(regionPx, regionPx))
                            layout((regionPx * scale).roundToInt(), (regionPx * scale).roundToInt()) {
                                placeable.place(0, 0)
                            }
                        }
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            transformOrigin = TransformOrigin(0f, 0f)
                        },
                ) {
                    Canvas(Modifier.fillMaxSize()) {
                        drawRect(Brush.linearGradient(Ink.Dusk, Offset.Zero, Offset(size.width * 1.15f, size.height * 0.55f)))
                    }
                    IslandScene(
                        snapshot = snapshot,
                        target = target,
                        home = home,
                        settings = drawn,
                        origin = Offset(leftPx.toFloat(), topPx.toFloat()),
                        locked = false,
                        actions = InertActions,
                        modifier = Modifier.fillMaxSize(),
                    )
                    // Over the capsule, as the real camera is: the hole is glass, not paint.
                    Canvas(Modifier.fillMaxSize()) {
                        val sensor = hole?.sensor?.offset(-leftPx.toFloat(), -topPx.toFloat()) ?: return@Canvas
                        val round = min(sensor.width, sensor.height) / 2f
                        val centre = Offset(sensor.centerX, sensor.centerY)
                        drawCircle(Color.Black, radius = round, center = centre)
                        drawCircle(Color(0xFF14171F), radius = round * 0.46f, center = centre)
                        drawCircle(Color(0xFF2B3350), radius = round * 0.16f, center = Offset(centre.x - round * 0.12f, centre.y - round * 0.12f))
                    }
                }
            }
        }
    }
}

/** How much of the short edge of a turned phone [SidewaysPreview] shows, and as much again inwards. */
private const val SIDEWAYS_SHARE = 0.6f

private val StatusTint = Color.White.copy(alpha = 0.55f)

private fun statusBarCenterY(display: DisplaySpec): Float =
    (if (display.statusBarHeightPx > 0) display.statusBarHeightPx.toFloat() else display.dp(28f)) / 2f

@Composable
private fun StatusClock(display: DisplaySpec, cutout: CutoutInfo) {
    val context = LocalContext.current
    val time = remember { DateFormat.format(if (DateFormat.is24HourFormat(context)) "H:mm" else "h:mm", Date()).toString() }
    val sensor = cutout.sensor
    val startPx = if (cutout.side == CutoutSide.LEFT && sensor != null) sensor.right + display.dp(10f) else display.dp(22f)
    val sizeDp = 13f
    val topPx = statusBarCenterY(display) - display.dp(sizeDp) * 0.62f
    // Sized in dp on purpose: the status bar of a real phone does not follow the font scale here.
    val fontSize = with(LocalDensity.current) { sizeDp.dp.toSp() }
    Text(
        time,
        style = TextStyle(fontSize = fontSize, fontWeight = FontWeight.Medium, color = StatusTint),
        maxLines = 1,
        modifier = Modifier.offset { IntOffset(startPx.roundToInt(), topPx.roundToInt()) },
    )
}

/** Signal, Wi-Fi and battery, just detailed enough to read as a status bar. */
private fun DrawScope.drawStatusIcons(display: DisplaySpec, cutout: CutoutInfo) {
    val unit = display.dp(1f)
    val centerY = statusBarCenterY(display)
    val sensor = cutout.sensor
    var right = if (cutout.side == CutoutSide.RIGHT && sensor != null) sensor.left - 10f * unit else size.width - 22f * unit

    val batteryWidth = 22f * unit
    val batteryHeight = 11f * unit
    drawRoundRect(
        StatusTint,
        topLeft = Offset(right - batteryWidth, centerY - batteryHeight / 2f),
        size = Size(batteryWidth, batteryHeight),
        cornerRadius = CornerRadius(3.2f * unit),
        style = Stroke(1.2f * unit),
    )
    drawRoundRect(
        StatusTint,
        topLeft = Offset(right - batteryWidth + 2.4f * unit, centerY - batteryHeight / 2f + 2.4f * unit),
        size = Size((batteryWidth - 4.8f * unit) * 0.7f, batteryHeight - 4.8f * unit),
        cornerRadius = CornerRadius(1.4f * unit),
    )
    right -= batteryWidth + 7f * unit

    val wedge = Path().apply {
        moveTo(right - 7f * unit, centerY + 5f * unit)
        lineTo(right - 14f * unit, centerY - 3f * unit)
        quadraticTo(right - 7f * unit, centerY - 8f * unit, right, centerY - 3f * unit)
        close()
    }
    drawPath(wedge, StatusTint)
    right -= 14f * unit + 6f * unit

    for (bar in 0 until 4) {
        val barHeight = (4f + bar * 2.4f) * unit
        val x = right - (4 - bar) * 4f * unit
        drawRoundRect(
            StatusTint,
            topLeft = Offset(x, centerY + 5.5f * unit - barHeight),
            size = Size(2.6f * unit, barHeight),
            cornerRadius = CornerRadius(1f * unit),
        )
    }
}

private fun RectPx.toRect() = Rect(left, top, right, bottom)

private fun DrawScope.drawCutout(display: DisplaySpec, cutout: CutoutInfo) {
    val sensor = cutout.sensor ?: return
    val rect = sensor.toRect()
    val round = min(rect.width, rect.height) / 2f
    val path = Path()
    if (cutout.attachedToTop) {
        val radius = min(rect.width / 2f, rect.height * 0.6f)
        path.addRoundRect(
            RoundRect(
                rect = Rect(rect.left, 0f, rect.right, rect.bottom),
                topLeft = CornerRadius.Zero,
                topRight = CornerRadius.Zero,
                bottomRight = CornerRadius(radius),
                bottomLeft = CornerRadius(radius),
            ),
        )
    } else {
        path.addRoundRect(RoundRect(rect, CornerRadius(round)))
    }
    drawPath(path, Color.Black)
    if (!cutout.attachedToTop) {
        // A hint of glass over the lens so the hole reads as a camera, not a blot.
        val lensX = if (rect.width > rect.height * 1.5f) rect.right - round else rect.center.x
        drawCircle(Color(0xFF14171F), radius = round * 0.46f, center = Offset(lensX, rect.center.y))
        drawCircle(Color(0xFF2B3350), radius = round * 0.16f, center = Offset(lensX - round * 0.12f, rect.center.y - round * 0.12f))
    }
}
