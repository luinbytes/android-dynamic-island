package dev.luinbytes.dynamicisland.geometry

import dev.luinbytes.dynamicisland.core.IslandPresentation
import java.io.File
import java.util.Locale
import kotlin.math.max
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Draws every preset in every mode to `app/build/island-geometry/` as SVG, with an `index.html`
 * contact sheet. Numbers prove the invariants; this is for looking at the proportions.
 */
class IslandGeometrySheetTest {

    private class Mode(val label: String, val tuning: GeometryTuning, val request: LayoutRequest)

    private val modes = listOf(
        Mode("Idle pill", GeometryTuning(showIdlePill = true), LayoutRequest(IslandPresentation.IDLE)),
        Mode("Compact, timer", GeometryTuning(), LayoutRequest(IslandPresentation.COMPACT, trailingDp = 46f)),
        Mode("Compact, music", GeometryTuning(), LayoutRequest(IslandPresentation.COMPACT, trailingDp = 26f)),
        Mode("Three activities", GeometryTuning(), LayoutRequest(IslandPresentation.MULTIPLE, trailingDp = 46f, bubbleCount = 2)),
        Mode("Pop up, one line", GeometryTuning(), LayoutRequest(IslandPresentation.ALERT, leadingDp = 84f, trailingDp = 28f)),
        Mode("Pop up, message", GeometryTuning(), LayoutRequest(IslandPresentation.ALERT, bodyHeightDp = 94f, bottomPadDp = 6f)),
        Mode("Expanded, media", GeometryTuning(), LayoutRequest(IslandPresentation.EXPANDED, bodyHeightDp = 140f, bottomPadDp = 8f)),
    )

    private fun n(value: Float) = String.format(Locale.US, "%.1f", value)

    private fun rect(r: RectPx, style: String, rx: Float = 0f) =
        """<rect x="${n(r.left)}" y="${n(r.top)}" width="${n(r.width)}" height="${n(r.height)}" rx="${n(rx)}" $style/>"""

    /** A rounded rectangle whose top and bottom corners differ, as on a notch body. */
    private fun body(r: RectPx, top: Float, bottom: Float): String {
        val path = "M${n(r.left + top)},${n(r.top)} H${n(r.right - top)} " +
            "A${n(top)},${n(top)} 0 0 1 ${n(r.right)},${n(r.top + top)} V${n(r.bottom - bottom)} " +
            "A${n(bottom)},${n(bottom)} 0 0 1 ${n(r.right - bottom)},${n(r.bottom)} H${n(r.left + bottom)} " +
            "A${n(bottom)},${n(bottom)} 0 0 1 ${n(r.left)},${n(r.bottom - bottom)} V${n(r.top + top)} " +
            "A${n(top)},${n(top)} 0 0 1 ${n(r.left + top)},${n(r.top)} Z"
        return """<path d="$path" fill="#000"/>"""
    }

    private fun svg(display: DisplaySpec, layout: IslandLayout, heightPx: Float): String {
        val d = display.density
        val w = display.widthPx.toFloat()
        val out = StringBuilder()
        out.append("""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${n(w)} ${n(heightPx)}" width="360" """)
        out.append("""height="${n(360f * heightPx / w)}">""")
        out.append("""<defs><linearGradient id="g" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#5b7cfa"/>""")
        out.append("""<stop offset="1" stop-color="#f29ac2"/></linearGradient></defs>""")
        out.append(rect(RectPx(0f, 0f, w, heightPx), """fill="url(#g)""""))
        // Status bar baseline, for judging how the body sits against the clock and icons.
        val status = display.statusBarHeightPx.toFloat()
        out.append("""<line x1="0" y1="${n(status)}" x2="${n(w)}" y2="${n(status)}" stroke="#fff" stroke-opacity="0.45" """)
        out.append("""stroke-width="${n(d)}" stroke-dasharray="${n(4f * d)} ${n(4f * d)}"/>""")

        if (layout.visible) {
            out.append(body(layout.pill, layout.topRadiusPx, layout.bottomRadiusPx))
            for (bubble in layout.bubbles) {
                out.append(rect(bubble, """fill="#000"""", bubble.width / 2f))
                out.append(rect(bubble.inset(bubble.width * 0.24f, bubble.width * 0.24f), """fill="#ff375f"""", bubble.width))
            }
            if (!layout.leading.isEmpty) {
                out.append(rect(layout.leading, """fill="#30d158" fill-opacity="0.28""""))
                val icon = minOf(IslandSizing.ICON_DP * d, layout.leading.width, layout.leading.height)
                val x = layout.leading.left + (layout.leading.width - icon) / 2f
                val y = layout.leading.centerY - icon / 2f
                out.append(rect(RectPx(x, y, x + icon, y + icon), """fill="#ff9f0a"""", icon * 0.28f))
            }
            if (!layout.trailing.isEmpty) {
                out.append(rect(layout.trailing, """fill="#64d2ff" fill-opacity="0.28""""))
                val bar = 11f * d
                val inner = layout.trailing.inset(1.5f * d, (layout.trailing.height - bar) / 2f)
                out.append(rect(inner, """fill="#ff9f0a"""", bar / 2f))
            }
            if (!layout.body.isEmpty) out.append(rect(layout.body, """fill="#ffd60a" fill-opacity="0.3"""", 6f * d))
        }

        // Drawn last, so a sensor the body fails to cover is impossible to miss.
        for (cutout in display.cutouts) {
            out.append(rect(cutout, """fill="none" stroke="#ff453a" stroke-width="${n(d)}" stroke-dasharray="${n(3f * d)} ${n(2f * d)}""""))
        }
        layout.cutout.sensor?.let { sensor ->
            val rx = minOf(sensor.width, sensor.height) / 2f
            val round = if (layout.cutout.attachedToTop) rx * 0.6f else rx
            out.append(rect(sensor, """fill="#1c1c1e" stroke="#8e8e93" stroke-width="${n(d * 0.75f)}"""", round))
            val lens = minOf(sensor.width, sensor.height) * 0.22f
            out.append("""<circle cx="${n(sensor.centerX)}" cy="${n(sensor.bottom - rx)}" r="${n(lens)}" fill="#0a2a55"/>""")
        }
        out.append("</svg>")
        return out.toString()
    }

    private fun slug(text: String) = text.lowercase(Locale.US).replace(Regex("[^a-z0-9]+"), "-").trim('-')

    @Test
    fun writeContactSheet() {
        val dir = File("build/island-geometry")
        dir.deleteRecursively()
        assertTrue(dir.mkdirs())

        val displays = DevicePresets.all + listOf(DevicePresets.landscape(DevicePresets.centerHole))
        val html = StringBuilder()
        html.append("<!doctype html><meta charset=\"utf-8\"><title>Island geometry</title><style>")
        html.append("body{font:12px system-ui,sans-serif;background:#111;color:#ddd;margin:16px}")
        html.append("table{border-collapse:collapse}td,th{padding:6px;vertical-align:top;text-align:left}")
        html.append("th{font-weight:600}img{display:block;border-radius:6px}small{color:#888}</style><table><tr><th></th>")
        for (mode in modes) html.append("<th>${mode.label}</th>")
        html.append("</tr>")

        var written = 0
        for (display in displays) {
            val tunings = modes.map { if (display.isLandscape) it.tuning.copy(landscapeMode = dev.luinbytes.dynamicisland.core.LandscapeMode.FULL) else it.tuning }
            val layouts = modes.mapIndexed { index, mode -> IslandGeometry.layout(display, tunings[index], mode.request) }
            val info = layouts.first().cutout
            html.append("<tr><th>${display.name}<br><small>${display.widthPx} x ${display.heightPx} @ ${display.density}<br>")
            html.append("${info.kind} ${info.side}${if (info.attachedToTop) ", joined to edge" else ""}</small></th>")
            for ((index, layout) in layouts.withIndex()) {
                // Compact modes share one crop so they can be compared across a row.
                val isCard = layout.mode == IslandPresentation.EXPANDED || layout.mode == IslandPresentation.ALERT
                val bottom = if (isCard) layout.pill.bottom else layouts.filter { it.body.isEmpty }.maxOf { it.bounds.bottom }
                val height = max(bottom, display.statusBarHeightPx.toFloat()) + 14f * display.density
                val name = "${slug(display.name)}--${slug(modes[index].label)}.svg"
                File(dir, name).writeText(svg(display, layout, height))
                written++
                html.append("<td><img src=\"$name\" width=\"360\"></td>")
            }
            html.append("</tr>")
        }
        html.append("</table>")
        File(dir, "index.html").writeText(html.toString())

        assertEquals(displays.size * modes.size, written)
        assertEquals(written + 1, dir.listFiles()!!.size)
    }
}
