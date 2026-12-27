package dev.luinbytes.dynamicisland.ui.scene

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.geometry.RectPx
import dev.luinbytes.dynamicisland.geometry.StatusSlots
import dev.luinbytes.dynamicisland.statusbar.BarBattery
import dev.luinbytes.dynamicisland.statusbar.BarFacts
import dev.luinbytes.dynamicisland.statusbar.BarItem
import dev.luinbytes.dynamicisland.statusbar.BarRinger
import dev.luinbytes.dynamicisland.statusbar.StatusBarPlan
import dev.luinbytes.dynamicisland.statusbar.StatusEnd
import dev.luinbytes.dynamicisland.statusbar.StatusStart

/** How long the ends take to come and go when a card or a pop up takes the pill. */
private const val STATUS_FADE_MS = 160
private const val OPEN_NOTIFICATIONS = "Open notifications"

/**
 * The phone's status bar at the two ends of the resting pill: the clock and the apps with notifications
 * at the near end, signal, battery and the rest at the far end. Null [slots] fade it away.
 *
 * @param onClock what a screen reader's press on the near end does, and [onStatus] one on the far
 * end. A finger's is read with every other touch on the pill.
 */
@Composable
internal fun StatusEnds(slots: StatusSlots?, facts: BarFacts?, origin: Offset, onClock: () -> Unit, onStatus: () -> Unit) {
    var last by remember { mutableStateOf<Pair<StatusSlots, BarFacts>?>(null) }
    val now = if (slots != null && facts != null) slots to facts else null
    SideEffect { if (now != null) last = now }
    val alpha by animateFloatAsState(if (now != null) 1f else 0f, tween(STATUS_FADE_MS), label = "status")
    val (shown, says) = now ?: last?.takeIf { alpha > 0f } ?: return
    Box(Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha }) {
        shown.start?.let { StartRow(it, says, Modifier.placeAt(shown.startRect, origin), onClock) }
        shown.end?.let { EndRow(it, says, Modifier.placeAt(shown.endRect, origin), onStatus) }
    }
}

/**
 * The same beside the pill of an activity, each half in a black capsule that comes out of the
 * pill and goes back into it the way a bubble does. A tap on one opens the card of its end.
 */
@Composable
internal fun StatusCapsules(
    slots: StatusSlots?,
    facts: BarFacts?,
    pillCenterX: Float,
    origin: Offset,
    liquid: LiquidBody?,
    onClock: () -> Unit,
    onStatus: () -> Unit,
) {
    val opens = if (facts?.apps.isNullOrEmpty()) OPEN_STATUS_CARD else OPEN_NOTIFICATIONS
    val pad = slots?.padPx ?: 0f
    val start = slots?.start
    val end = slots?.end
    StatusCapsule(slots?.startRect?.takeIf { start != null && facts != null }?.inset(-pad, 0f), start to facts, pillCenterX, origin, liquid, opens, onClock) { (of, says) ->
        if (of != null && says != null) StartRow(of, says)
    }
    StatusCapsule(slots?.endRect?.takeIf { end != null && facts != null }?.inset(-pad, 0f), end to facts, pillCenterX, origin, liquid, OPEN_STATUS_CARD, onStatus) { (of, says) ->
        if (of != null && says != null) EndRow(of, says)
    }
}

@Composable
private fun <T> StatusCapsule(
    rect: RectPx?,
    says: T,
    pillCenterX: Float,
    origin: Offset,
    liquid: LiquidBody?,
    opens: String,
    onTap: () -> Unit,
    content: @Composable (T) -> Unit,
) {
    var last by remember { mutableStateOf<Pair<RectPx, T>?>(null) }
    val now = rect?.let { it to says }
    SideEffect { if (now != null) last = now }
    val calm = LocalMotion.current.calm
    val scale by animateFloatAsState(
        if (now != null) 1f else 0f,
        if (calm) tween(STATUS_FADE_MS) else spring(dampingRatio = 0.82f, stiffness = 420f),
        label = "status capsule",
    )
    val gone by remember { derivedStateOf { scale <= 0.001f } }
    val (at, shown) = now ?: last?.takeIf { !gone } ?: return
    val slide: AnimationSpec<Float> = if (calm) snap() else spring(dampingRatio = 0.86f, stiffness = 520f)
    val left by animateFloatAsState(at.left, slide, label = "status left")
    val width by animateFloatAsState(at.width, slide, label = "status width")
    fun drawn() = RectPx(left, at.top, left + width, at.bottom)
    val keyline = with(LocalDensity.current) { 1.dp.toPx() }
    val density = LocalDensity.current.density
    val joining by remember { derivedStateOf { LiquidMerge.joining(scale) } }
    Box(
        Modifier
            .placeAt(drawn(), origin)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = now != null,
                onClickLabel = opens,
                role = Role.Button,
                onClick = onTap,
            )
            .graphicsLayer {
                val s = scale.coerceAtLeast(0f)
                scaleX = s
                scaleY = s
                val joined = liquid != null && joining && LiquidMerge.beside(liquid.shape().rect, drawn(), density)
                alpha = if (joined) (s * 6f).coerceIn(0f, 1f) else s.coerceIn(0f, 1f)
                transformOrigin = TransformOrigin(if (at.centerX >= pillCenterX) 0f else 1f, 0.5f)
            }
            .drawBehind { capsule(keyline) },
        Alignment.Center,
    ) { content(shown) }
    if (liquid != null && joining) {
        LiquidJoint(
            liquid = liquid,
            bubble = { LiquidMerge.scaled(drawn(), scale, pillCenterX) },
            rowHeight = { at.height },
            scale = { scale },
            origin = origin,
        )
    }
}

@Composable
private fun StartRow(start: StatusStart, facts: BarFacts, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) = Row(
    modifier.clearAndSetSemantics {
        contentDescription = startSpoken(facts)
        if (onClick != null && facts.apps.isNotEmpty()) {
            role = Role.Button
            onClick(OPEN_NOTIFICATIONS) {
                onClick()
                true
            }
        }
    },
    verticalAlignment = Alignment.CenterVertically,
) {
    SceneText(facts.time, SceneType.Compact)
    if (start.faces > 0) {
        Spacer(Modifier.width(StatusBarPlan.CLOCK_GAP_DP.dp))
        AppFaces(facts.apps.take(start.faces))
    }
    if (start.more > 0) {
        Spacer(Modifier.width(StatusBarPlan.MORE_GAP_DP.dp))
        SceneText("+${start.more}", SceneType.Compact.copy(color = SceneColors.InkSecondary))
    }
}

@Composable
private fun EndRow(end: StatusEnd, facts: BarFacts, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) = Row(
    modifier.clearAndSetSemantics {
        contentDescription = endSpoken(facts)
        if (onClick != null) {
            role = Role.Button
            onClick(OPEN_STATUS_CARD) {
                onClick()
                true
            }
        }
    },
    horizontalArrangement = Arrangement.spacedBy(StatusBarPlan.ITEM_GAP_DP.dp, Alignment.End),
    verticalAlignment = Alignment.CenterVertically,
) {
    for (item in end.items) StatusItem(item, facts)
}

private fun startSpoken(facts: BarFacts): String =
    if (facts.apps.isEmpty() || !facts.showApps) facts.time else "${facts.time}, notifications from ${facts.apps.size} apps"

internal fun endSpoken(facts: BarFacts): String = buildList {
    val items = facts.items
    if (BarItem.AIRPLANE in items) add("Airplane mode")
    if (facts.noService && BarItem.SIGNAL in items) add("No mobile service")
    if (BarItem.ROAMING in items) add("Roaming")
    if (BarItem.WIFI in items) add(if (facts.wifiOnline) "Wi-Fi" else "Wi-Fi without internet")
    if (BarItem.HOTSPOT in items) add("Hotspot on")
    if (BarItem.DATA_SAVER in items) add("Data Saver on")
    if (BarItem.VPN in items) add("VPN on")
    if (BarItem.DO_NOT_DISTURB in items) add("Do Not Disturb on")
    if (BarItem.RINGER in items) add(if (facts.ringer == BarRinger.VIBRATE) "Vibrate" else "Silent")
    if (BarItem.ALARM in items) add("Alarm set")
    facts.battery?.let { add("Battery ${it.percent}%" + if (it.charging) ", charging" else "") }
}.joinToString(", ")

/** The logos of [apps], each lying partly over the one before, with black around it. */
@Composable
private fun AppFaces(apps: List<String>) {
    val size = StatusBarPlan.FACE_DP.dp
    val step = StatusBarPlan.FACE_STEP_DP.dp
    Box(Modifier.width(size + step * (apps.size - 1))) {
        apps.forEachIndexed { index, app ->
            Box(
                Modifier
                    .offset(x = step * index)
                    .size(size)
                    .drawBehind { drawCircle(Color.Black, radius = this.size.minDimension / 2f + 1.5.dp.toPx()) },
            ) {
                IslandIconView(IslandIcon.App(app), SceneColors.Ink, size, Modifier.clip(CircleShape))
            }
        }
    }
}

@Composable
internal fun StatusItem(item: BarItem, facts: BarFacts) {
    when (item) {
        BarItem.ALARM -> StatusGlyph(StatusGlyphs.alarm)
        BarItem.DO_NOT_DISTURB -> StatusGlyph(StatusGlyphs.doNotDisturb)
        BarItem.BLUETOOTH -> StatusGlyph(StatusGlyphs.bluetooth)
        BarItem.RINGER -> StatusGlyph(if (facts.ringer == BarRinger.VIBRATE) StatusGlyphs.vibrate else StatusGlyphs.silent)
        BarItem.DATA_SAVER -> Canvas(Modifier.size(StatusBarPlan.GLYPH_DP.dp)) { dataSaver() }
        BarItem.VPN -> StatusGlyph(StatusGlyphs.key)
        BarItem.HOTSPOT -> Canvas(Modifier.size(StatusBarPlan.GLYPH_DP.dp)) { hotspot() }
        BarItem.AIRPLANE -> StatusGlyph(StatusGlyphs.airplane)
        BarItem.WIFI -> Canvas(Modifier.size(StatusBarPlan.WIFI_DP.dp, 13.dp)) { wifi(facts.wifi ?: 0, facts.wifiOnline) }
        BarItem.NETWORK -> SceneText(facts.network, SceneType.Compact)
        BarItem.ROAMING -> SceneText(StatusBarPlan.ROAMING, SceneType.Compact)
        BarItem.SIGNAL -> Canvas(Modifier.size(StatusBarPlan.SIGNAL_DP.dp, 12.dp)) { signal(if (facts.noService) 0 else facts.signal ?: 0, crossed = facts.noService) }
        BarItem.BATTERY -> facts.battery?.let { BatteryPill(it) }
    }
}

@Composable
private fun StatusGlyph(path: Path) = Canvas(Modifier.size(StatusBarPlan.GLYPH_DP.dp)) { glyph(path) }

private fun DrawScope.glyph(path: Path) =
    scale(size.minDimension / StatusGlyphs.GRID, pivot = Offset.Zero) { drawPath(path, SceneColors.Ink) }

private val Faint = Color.White.copy(alpha = 0.35f)

private fun DrawScope.signal(level: Int, crossed: Boolean) {
    val bars = 4
    val bar = size.width / (bars + (bars - 1) * 0.6f)
    for (index in 0 until bars) {
        val height = size.height * (0.4f + 0.2f * index)
        drawRoundRect(
            if (index < level) SceneColors.Ink else Faint,
            topLeft = Offset(index * bar * 1.6f, size.height - height),
            size = Size(bar, height),
            cornerRadius = CornerRadius(bar / 3f),
        )
    }
    if (crossed) {
        val stroke = bar * 0.55f
        val from = Offset(size.width * 0.12f, size.height * 0.08f)
        val to = Offset(size.width * 0.94f, size.height * 0.96f)
        drawLine(Color.Black, from, to, stroke * 2.6f, StrokeCap.Round)
        drawLine(SceneColors.Ink, from, to, stroke, StrokeCap.Round)
    }
}

/** A dot with two open rings around it, as a phone draws the hotspot it is sharing. */
private fun DrawScope.hotspot() {
    val centre = Offset(size.width / 2f, size.height * 0.56f)
    val stroke = size.minDimension / 9f
    drawCircle(SceneColors.Ink, stroke * 1.2f, centre)
    for (ring in 1..2) {
        val r = size.minDimension * (0.1f + 0.17f * ring)
        drawArc(SceneColors.Ink, 135f, 270f, false, Offset(centre.x - r, centre.y - r), Size(2f * r, 2f * r), style = Stroke(stroke, cap = StrokeCap.Round))
    }
}

/** A ring with one part set apart and a plus inside, Android's sign for Data Saver. */
private fun DrawScope.dataSaver() {
    val stroke = size.minDimension / 7f
    val r = size.minDimension / 2f - stroke / 2f
    val box = Size(2f * r, 2f * r)
    val corner = Offset(center.x - r, center.y - r)
    drawArc(SceneColors.Ink, -80f, 250f, false, corner, box, style = Stroke(stroke))
    drawArc(Faint, 180f, 90f, false, corner, box, style = Stroke(stroke))
    val arm = size.minDimension * 0.19f
    drawLine(SceneColors.Ink, Offset(center.x - arm, center.y), Offset(center.x + arm, center.y), stroke * 0.8f)
    drawLine(SceneColors.Ink, Offset(center.x, center.y - arm), Offset(center.x, center.y + arm), stroke * 0.8f)
}

/** A dot and three arcs, the outer ones faint when the signal is weak. All faint beside a "!" when it does not reach the internet. */
private fun DrawScope.wifi(level: Int, online: Boolean) {
    val level = if (online) level else 0
    val sweep = 90f
    val radius = size.width / 2f / kotlin.math.sin(Math.toRadians(sweep / 2.0)).toFloat()
    val stroke = radius / 6f
    val centre = Offset(size.width / 2f, size.height)
    drawCircle(if (level > 0) SceneColors.Ink else Faint, stroke * 0.9f, centre.copy(y = size.height - stroke * 0.7f))
    for (arc in 1..3) {
        val r = radius * (0.12f + 0.27f * arc)
        drawArc(
            if (level > arc) SceneColors.Ink else Faint,
            startAngle = 270f - sweep / 2f,
            sweepAngle = sweep,
            useCenter = false,
            topLeft = Offset(centre.x - r, centre.y - r),
            size = Size(2f * r, 2f * r),
            style = Stroke(stroke, cap = StrokeCap.Round),
        )
    }
    if (!online) {
        val mark = size.width * 0.13f
        val x = size.width - mark / 2f
        drawLine(SceneColors.Ink, Offset(x, size.height * 0.3f), Offset(x, size.height * 0.68f), mark, StrokeCap.Round)
        drawCircle(SceneColors.Ink, mark * 0.6f, Offset(x, size.height - mark * 0.6f))
    }
}

/** The phone's own way of showing it: filled as far as it is charged, with the number inside. */
@Composable
private fun BatteryPill(battery: BarBattery) {
    val fill = when {
        battery.charging -> Color(0xFF1FC94F)
        battery.saver -> Color(0xFFFFC917)
        battery.low -> Color(0xFFF0372B)
        else -> SceneColors.Ink
    }
    val share = battery.percent.coerceIn(0, 100) / 100f
    val number = SceneType.style(10.5.sp, FontWeight.SemiBold, lineHeight = 13.sp)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(StatusBarPlan.BATTERY_DP.dp, 13.dp).drawBehind {
                val corner = CornerRadius(4.dp.toPx())
                drawRoundRect(Faint, cornerRadius = corner)
                clipRect(right = size.width * share) { drawRoundRect(fill, cornerRadius = corner) }
            },
        ) {
            if (!battery.numbered) return@Box
            // Twice, so the number reads on the filled part and on the empty part.
            Box(Modifier.fillMaxSize().drawWithContent { clipRect(left = size.width * share) { this@drawWithContent.drawContent() } }, Alignment.Center) {
                SceneText(battery.percent.toString(), number)
            }
            Box(Modifier.fillMaxSize().drawWithContent { clipRect(right = size.width * share) { this@drawWithContent.drawContent() } }, Alignment.Center) {
                SceneText(battery.percent.toString(), number.copy(color = if (battery.low) Color.White else Color.Black))
            }
        }
        if (battery.charging) Canvas(Modifier.width(StatusBarPlan.BOLT_DP.dp).height(9.dp)) { glyph(StatusGlyphs.bolt) }
    }
}

/** 24 unit outlines from Google's Material Symbols, Apache 2.0. */
private object StatusGlyphs {
    const val GRID = 24f

    private fun path(data: String): Path = PathParser().parsePathString(data).toPath()

    val bluetooth = path(
        "M17.71,7.71L12,2h-1v7.59L6.41,5L5,6.41L10.59,12L5,17.59L6.41,19L11,14.41V22h1l5.71,-5.71L13.41,12L17.71,7.71z" +
            "M13,5.83l1.88,1.88L13,9.59V5.83zM14.88,16.29L13,18.17v-3.76L14.88,16.29z",
    )
    val vibrate = path(
        "M0,15h2V9H0V15zM3,17h2V7H3V17zM22,9v6h2V9H22zM19,17h2V7h-2V17zM16.5,3h-9C6.67,3 6,3.67 6,4.5v15C6,20.33 6.67,21 7.5,21h9" +
            "c0.83,0 1.5,-0.67 1.5,-1.5v-15C18,3.67 17.33,3 16.5,3zM16,19H8V5h8V19z",
    )
    val silent = path(
        "M20,18.69L7.84,6.14L5.27,3.49L4,4.76l2.8,2.8v0.01C6.28,8.56 6,9.73 6,10.99v5l-2,2v1h13.73l2,2L21,19.72L20,18.69z" +
            "M12,22c1.11,0 2,-0.89 2,-2h-4C10,21.11 10.89,22 12,22zM18,14.68V11c0,-3.08 -1.64,-5.64 -4.5,-6.32V4c0,-0.83 -0.67,-1.5 " +
            "-1.5,-1.5S10.5,3.17 10.5,4v0.68c-0.51,0.12 -0.99,0.29 -1.42,0.51L18,14.68z",
    )
    val doNotDisturb = path("M12,2C6.48,2 2,6.48 2,12s4.48,10 10,10s10,-4.48 10,-10S17.52,2 12,2zM17,13H7v-2h10V13z")
    val airplane = path(
        "M21,16v-2l-8,-5V3.5C13,2.67 12.33,2 11.5,2S10,2.67 10,3.5V9l-8,5v2l8,-2.5V19l-2,1.5V22l3.5,-1l3.5,1v-1.5L13,19v-5.5L21,16z",
    )
    val alarm = path(
        "M22,5.72l-4.6,-3.86l-1.29,1.53l4.6,3.86L22,5.72zM7.88,3.39L6.6,1.86L2,5.71l1.29,1.53L7.88,3.39zM12.5,8H11v6l4.75,2.85" +
            "l0.75,-1.23l-4,-2.37V8zM12,4c-4.97,0 -9,4.03 -9,9s4.02,9 9,9c4.97,0 9,-4.03 9,-9S16.97,4 12,4zM12,20c-3.87,0 -7,-3.13 -7,-7" +
            "s3.13,-7 7,-7s7,3.13 7,7S15.87,20 12,20z",
    )
    val key = path(
        "M12.65,10C11.83,7.67 9.61,6 7,6c-3.31,0 -6,2.69 -6,6s2.69,6 6,6c2.61,0 4.83,-1.67 5.65,-4H17v4h4v-4h2v-4H12.65z" +
            "M7,14c-1.1,0 -2,-0.9 -2,-2s0.9,-2 2,-2s2,0.9 2,2S8.1,14 7,14z",
    )
    val bolt = path("M14,2L5,13.5h6L9.5,22L19,10h-6.2L14,2z")
}