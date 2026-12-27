package dev.luinbytes.dynamicisland.ui.scene

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.luinbytes.dynamicisland.core.BatteryStyle
import dev.luinbytes.dynamicisland.statusbar.BarBattery
import dev.luinbytes.dynamicisland.statusbar.BatteryShape

/** The [battery] in the user's style, exactly as wide as [BatteryShape] says. It has no words for a screen reader: see [endSpoken]. */
@Composable
internal fun BatteryMark(battery: BarBattery, modifier: Modifier = Modifier) {
    val width = BatteryShape.bodyDp(battery, LocalDensity.current.fontScale).dp
    val body = Modifier.width(width)
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        when (battery.style) {
            BatteryStyle.LINE -> LineBattery(battery, body)
            BatteryStyle.BESIDE -> CellBattery(battery, body)
            BatteryStyle.RING -> RingBattery(battery, body.height(width))
            BatteryStyle.BADGE -> BadgeBattery(battery, body)
            BatteryStyle.NUMBER -> Box(body, Alignment.Center) { BatteryNumber(battery, battery.colour) }
            BatteryStyle.CLASSIC -> ClassicBattery(battery, body)
        }
        if (battery.charging) ChargingBolt()
    }
}

private val BarBattery.share: Float get() = percent.coerceIn(0, 100) / 100f

private val BarBattery.colour: Color
    get() = when {
        charging -> Color(0xFF1FC94F)
        saver -> Color(0xFFFFC917)
        low -> Color(0xFFF0372B)
        else -> SceneColors.Ink
    }

/** Never cut short: a typeface a little wider than the plan's guess reaches into the black around it. */
@Composable
private fun BatteryNumber(battery: BarBattery, colour: Color, weight: FontWeight = FontWeight.Medium) {
    val size = BatteryShape.numberSp(battery).sp
    SceneText(BatteryShape.number(battery), SceneType.style(size, weight, colour), Modifier.wrapContentSize(unbounded = true))
}

@Composable
private fun LineBattery(battery: BarBattery, modifier: Modifier) {
    if (!battery.numbered) {
        Canvas(modifier.height(BatteryShape.LINE_BARE_HEIGHT_DP.dp)) { level(battery) }
        return
    }
    Box(modifier.height(BatteryShape.LINE_BOX_DP.dp), Alignment.Center) {
        BatteryNumber(battery, SceneColors.Ink)
        Canvas(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(BatteryShape.LINE_HEIGHT_DP.dp)) { level(battery) }
    }
}

/** A round ended bar, filled as far as the battery is charged and never less than a dot. */
private fun DrawScope.level(battery: BarBattery) {
    val corner = CornerRadius(size.height / 2f)
    drawRoundRect(Faint, cornerRadius = corner)
    drawRoundRect(battery.colour, size = size.copy(width = maxOf(size.width * battery.share, size.height)), cornerRadius = corner)
}

@Composable
private fun CellBattery(battery: BarBattery, modifier: Modifier) = Row(modifier, verticalAlignment = Alignment.CenterVertically) {
    if (battery.numbered) {
        Box(Modifier.weight(1f), Alignment.Center) { BatteryNumber(battery, SceneColors.Ink) }
        Spacer(Modifier.width(BatteryShape.CELL_GAP_DP.dp))
    }
    Canvas(Modifier.size((BatteryShape.CELL_DP + BatteryShape.CELL_TIP_DP).dp, BatteryShape.CELL_HEIGHT_DP.dp)) { cell(battery) }
}

private val CellEdge = Color.White.copy(alpha = 0.6f)

private fun DrawScope.cell(battery: BarBattery) {
    val line = 1.2.dp.toPx()
    val inset = line + 1.dp.toPx()
    val case = size.copy(width = BatteryShape.CELL_DP.dp.toPx())
    drawRoundRect(CellEdge, Offset(line / 2f, line / 2f), Size(case.width - line, case.height - line), CornerRadius(3.5.dp.toPx()), Stroke(line))
    val tip = Size(1.5.dp.toPx(), size.height * 0.4f)
    drawRoundRect(CellEdge, Offset(size.width - tip.width, (size.height - tip.height) / 2f), tip, CornerRadius(tip.width / 2f))
    val room = Size(case.width - 2f * inset, case.height - 2f * inset)
    drawRoundRect(battery.colour, Offset(inset, inset), room.copy(width = maxOf(room.width * battery.share, 1.5.dp.toPx())), CornerRadius(1.8.dp.toPx()))
}

@Composable
private fun RingBattery(battery: BarBattery, modifier: Modifier) = Box(
    modifier.drawBehind {
        val stroke = BatteryShape.RING_STROKE_DP.dp.toPx()
        val corner = Offset(stroke / 2f, stroke / 2f)
        val box = Size(size.width - stroke, size.height - stroke)
        drawArc(Faint, 0f, 360f, false, corner, box, style = Stroke(stroke))
        drawArc(battery.colour, -90f, 360f * battery.share, false, corner, box, style = Stroke(stroke, cap = StrokeCap.Round))
    },
    Alignment.Center,
) {
    if (battery.numbered) BatteryNumber(battery, SceneColors.Ink, FontWeight.SemiBold)
}

@Composable
private fun BadgeBattery(battery: BarBattery, modifier: Modifier) = Box(
    modifier.height(BatteryShape.BADGE_HEIGHT_DP.dp).drawBehind { drawRoundRect(battery.colour, cornerRadius = CornerRadius(5.5.dp.toPx())) },
    Alignment.Center,
) { BatteryNumber(battery, Color.Black, FontWeight.SemiBold) }

/** Filled as far as it is charged, with the number over the fill. */
@Composable
private fun ClassicBattery(battery: BarBattery, modifier: Modifier) {
    val share = battery.share
    val number = SceneType.style(10.5.sp, FontWeight.SemiBold, lineHeight = 13.sp)
    Box(
        modifier.height(BatteryShape.CLASSIC_HEIGHT_DP.dp).drawBehind {
            val corner = CornerRadius(4.dp.toPx())
            drawRoundRect(Faint, cornerRadius = corner)
            clipRect(right = size.width * share) { drawRoundRect(battery.colour, cornerRadius = corner) }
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
}
