package dev.luinbytes.dynamicisland.statusbar

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.view.View
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.vector.PathParser
import dev.luinbytes.dynamicisland.geometry.RectPx

/** Where the bar's content may go, and how high its middle line is. Display pixels. */
internal data class BarPlace(
    val widthPx: Float,
    val heightPx: Float,
    val centerYPx: Float,
    /** The Island with its bubbles, and the camera. */
    val obstacles: List<RectPx>,
    /** Android's camera and microphone dot, while it shows. */
    val dot: RectPx?,
    val density: Float,
)

/**
 * Island's own status bar: clock and notification icons left of the Island, the phone's state
 * right of it. Only the icons are drawn. There is no background, so the app underneath shows
 * through as it does under the phone's own bar.
 */
@RequiresApi(Build.VERSION_CODES.S)
internal class StatusBarView(context: Context) : View(context) {
    private var facts = BarFacts()
    private var place = BarPlace(0f, 0f, 0f, emptyList(), null, 1f)
    private var ink = Color.WHITE

    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create(Typeface.DEFAULT, 500, false) }
    private val shape = Paint(Paint.ANTI_ALIAS_FLAG)
    private val image = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val rect = RectF()

    init {
        // The phone's own bar is what a screen reader reads.
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    fun show(facts: BarFacts, place: BarPlace, darkIcons: Boolean) {
        val ink = if (darkIcons) DARK_INK else Color.WHITE
        if (facts == this.facts && place == this.place && ink == this.ink) return
        this.facts = facts
        this.place = place
        if (ink != this.ink || image.colorFilter == null) image.colorFilter = PorterDuffColorFilter(ink, PorterDuff.Mode.SRC_IN)
        this.ink = ink
        invalidate()
    }

    private fun dp(value: Float) = value * place.density

    override fun onDraw(canvas: Canvas) {
        val (left, right) = StatusBarPlan.zones(place.widthPx, place.heightPx, dp(PAD), dp(CLEAR), place.obstacles, place.dot)
        drawLeft(canvas, left)
        drawRight(canvas, right)
    }

    private fun drawLeft(canvas: Canvas, zone: BarZone) {
        text.textSize = dp(CLOCK_TEXT)
        val clock = text.measureText(facts.time)
        val icon = dp(StatusBarSource.ICON_DP)
        val plan = StatusBarPlan.left(zone, clock, icon, dp(ICON_GAP), dp(DOT), facts.icons.size)
        if (!plan.clock) return
        drawText(canvas, facts.time, zone.left)
        var x = zone.left + clock
        for (bitmap in facts.icons.take(plan.icons)) {
            x += dp(ICON_GAP)
            canvas.drawBitmap(bitmap, x, place.centerYPx - icon / 2f, image)
            x += icon
        }
        if (plan.dot) {
            shape.color = ink
            canvas.drawCircle(x + dp(ICON_GAP) + dp(DOT) / 2f, place.centerYPx, dp(DOT) / 2f, shape)
        }
    }

    private fun drawRight(canvas: Canvas, zone: BarZone) {
        text.textSize = dp(NETWORK_TEXT)
        val placed = StatusBarPlan.right(zone, facts.items.associateWith(::widthOf), dp(ITEM_GAP))
        for ((item, x) in placed) when (item) {
            BarItem.ALARM -> glyph(canvas, Glyphs.alarm, x)
            BarItem.DO_NOT_DISTURB -> glyph(canvas, Glyphs.doNotDisturb, x)
            BarItem.BLUETOOTH -> glyph(canvas, Glyphs.bluetooth, x)
            BarItem.RINGER -> glyph(canvas, if (facts.ringer == BarRinger.VIBRATE) Glyphs.vibrate else Glyphs.silent, x)
            BarItem.VPN -> glyph(canvas, Glyphs.key, x)
            BarItem.AIRPLANE -> glyph(canvas, Glyphs.airplane, x)
            BarItem.WIFI -> wifi(canvas, x, facts.wifi ?: 0)
            BarItem.NETWORK -> {
                text.textSize = dp(NETWORK_TEXT)
                drawText(canvas, facts.network, x)
            }
            BarItem.SIGNAL -> signal(canvas, x, facts.signal ?: 0)
            BarItem.BATTERY -> facts.battery?.let { battery(canvas, x, it) }
        }
    }

    private fun widthOf(item: BarItem): Float = when (item) {
        BarItem.NETWORK -> text.measureText(facts.network)
        BarItem.SIGNAL -> dp(SIGNAL_WIDTH)
        BarItem.WIFI -> dp(WIFI_WIDTH)
        BarItem.BATTERY -> dp(BATTERY_WIDTH + if (facts.battery?.charging == true) BOLT_WIDTH else 0f)
        else -> dp(GLYPH)
    }

    private fun drawText(canvas: Canvas, value: String, x: Float, y: Float = place.centerYPx, color: Int = ink) {
        text.color = color
        canvas.drawText(value, x, y - (text.descent() + text.ascent()) / 2f, text)
    }

    private fun glyph(canvas: Canvas, path: Path, x: Float, size: Float = dp(GLYPH), color: Int = ink) {
        shape.color = color
        canvas.save()
        canvas.translate(x, place.centerYPx - size / 2f)
        canvas.scale(size / Glyphs.GRID, size / Glyphs.GRID)
        canvas.drawPath(path, shape)
        canvas.restore()
    }

    private fun faint(color: Int) = Color.argb(FAINT, Color.red(color), Color.green(color), Color.blue(color))

    private fun signal(canvas: Canvas, x: Float, level: Int) {
        val bar = dp(SIGNAL_WIDTH) / (BARS + (BARS - 1) * 0.6f)
        val bottom = place.centerYPx + dp(SIGNAL_HEIGHT) / 2f
        for (index in 0 until BARS) {
            val height = dp(SIGNAL_HEIGHT) * (0.4f + 0.2f * index)
            val start = x + index * bar * 1.6f
            shape.color = if (index < level) ink else faint(ink)
            rect.set(start, bottom - height, start + bar, bottom)
            canvas.drawRoundRect(rect, bar / 3f, bar / 3f, shape)
        }
    }

    /** A dot and three arcs, the outer ones faint when the signal is weak. */
    private fun wifi(canvas: Canvas, x: Float, level: Int) {
        val width = dp(WIFI_WIDTH)
        val radius = width / 2f / kotlin.math.sin(Math.toRadians(WIFI_SWEEP / 2.0)).toFloat()
        val centerX = x + width / 2f
        val bottom = place.centerYPx + radius / 2f
        val stroke = radius / 6f
        shape.color = if (level > 0) ink else faint(ink)
        canvas.drawCircle(centerX, bottom - stroke * 0.7f, stroke * 0.9f, shape)
        shape.style = Paint.Style.STROKE
        shape.strokeWidth = stroke
        shape.strokeCap = Paint.Cap.ROUND
        for (arc in 1..3) {
            val r = radius * (0.12f + 0.27f * arc)
            shape.color = if (level > arc) ink else faint(ink)
            rect.set(centerX - r, bottom - r, centerX + r, bottom + r)
            canvas.drawArc(rect, 270f - WIFI_SWEEP / 2f, WIFI_SWEEP, false, shape)
        }
        shape.style = Paint.Style.FILL
    }

    private fun battery(canvas: Canvas, x: Float, battery: BarBattery) {
        val width = dp(BATTERY_WIDTH)
        val height = dp(BATTERY_HEIGHT)
        val radius = dp(BATTERY_RADIUS)
        val top = place.centerYPx - height / 2f
        val fill = when {
            battery.charging -> CHARGING
            battery.saver -> SAVER
            battery.low -> LOW
            else -> ink
        }
        rect.set(x, top, x + width, top + height)
        shape.color = faint(ink)
        canvas.drawRoundRect(rect, radius, radius, shape)
        canvas.save()
        canvas.clipRect(x, top, x + width * battery.percent.coerceIn(0, 100) / 100f, top + height)
        shape.color = fill
        canvas.drawRoundRect(rect, radius, radius, shape)
        canvas.restore()
        text.textSize = dp(BATTERY_TEXT)
        val label = battery.percent.toString()
        // On a fill of the icon colour the number has to be its opposite; on green, amber and red black and white both read.
        val onFill = if (fill == ink) (if (ink == Color.WHITE) Color.BLACK else Color.WHITE) else if (fill == LOW) Color.WHITE else Color.BLACK
        val start = x + (width - text.measureText(label)) / 2f
        val edge = x + width * battery.percent.coerceIn(0, 100) / 100f
        clipped(canvas, x, edge) { drawText(canvas, label, start, color = onFill) }
        clipped(canvas, edge, x + width) { drawText(canvas, label, start) }
        if (battery.charging) glyph(canvas, Glyphs.bolt, x + width - dp(1f), size = dp(BOLT_WIDTH + 2f))
    }

    private inline fun clipped(canvas: Canvas, from: Float, to: Float, draw: () -> Unit) {
        canvas.save()
        canvas.clipRect(from, 0f, to, place.heightPx)
        draw()
        canvas.restore()
    }

    /** 24 unit outlines from Google's Material Symbols, Apache 2.0. */
    private object Glyphs {
        const val GRID = 24f

        private fun path(data: String): Path = PathParser().parsePathString(data).toPath().asAndroidPath()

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

    /** Sizes in dp, measured from a screenshot of the stock bar on a Pixel 9 Pro XL. */
    private companion object {
        const val PAD = 27f

        /** Between the Island and what stands beside it. */
        const val CLEAR = 6f
        const val CLOCK_TEXT = 14f
        const val NETWORK_TEXT = 13f
        const val ICON_GAP = 7f
        const val DOT = 4f
        const val ITEM_GAP = 4f
        const val GLYPH = 15f
        const val SIGNAL_WIDTH = 16f
        const val SIGNAL_HEIGHT = 12f
        const val BARS = 4
        const val WIFI_WIDTH = 17f
        const val WIFI_SWEEP = 90f
        const val BATTERY_WIDTH = 24f
        const val BATTERY_HEIGHT = 13f
        const val BATTERY_RADIUS = 4f
        const val BATTERY_TEXT = 10.5f
        const val BOLT_WIDTH = 7f

        const val FAINT = 0x59
        const val DARK_INK = 0xE6000000.toInt()
        const val CHARGING = 0xFF1FC94F.toInt()
        const val SAVER = 0xFFFFC917.toInt()
        const val LOW = 0xFFF0372B.toInt()
    }
}
