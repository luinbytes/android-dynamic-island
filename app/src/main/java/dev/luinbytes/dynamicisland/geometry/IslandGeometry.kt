package dev.luinbytes.dynamicisland.geometry

import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandPlacement
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandTemplate
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** A rectangle in physical pixels, in the coordinate space of the display's current rotation. */
data class RectPx(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
    val isEmpty: Boolean get() = width <= 0f || height <= 0f

    fun offset(dx: Float, dy: Float) = RectPx(left + dx, top + dy, right + dx, bottom + dy)

    fun inset(dx: Float, dy: Float) = RectPx(left + dx, top + dy, right - dx, bottom - dy)

    fun union(other: RectPx) = RectPx(
        min(left, other.left),
        min(top, other.top),
        max(right, other.right),
        max(bottom, other.bottom),
    )

    fun contains(x: Float, y: Float): Boolean = x >= left && x < right && y >= top && y < bottom

    fun intersects(other: RectPx): Boolean =
        left < other.right && other.left < right && top < other.bottom && other.top < bottom

    fun overlapsHorizontally(other: RectPx): Boolean = left < other.right && other.left < right

    companion object {
        val Zero = RectPx(0f, 0f, 0f, 0f)
    }
}

/**
 * Everything the geometry needs to know about one display, read from the platform by
 * `DisplayProbe` or supplied by a preset. No Android types, so it can be tested on the JVM.
 */
data class DisplaySpec(
    val widthPx: Int,
    val heightPx: Int,
    /** Pixels per dp. */
    val density: Float,
    /** Surface rotation, 0 to 3. */
    val rotation: Int = 0,
    val statusBarHeightPx: Int = 0,
    /** `DisplayCutout.getBoundingRects()`. Often a coarse approximation that reaches the edge. */
    val cutouts: List<RectPx> = emptyList(),
    /** Bounds of `DisplayCutout.getCutoutPath()` on API 31+: the true outline of the sensor. */
    val cutoutPathBounds: RectPx? = null,
    val name: String = "",
) {
    val isLandscape: Boolean get() = widthPx > heightPx

    fun dp(value: Float): Float = value * density
}

enum class CutoutKind {
    /** No usable top cutout: under-display camera, a bezel, a pop-up camera, or landscape. */
    NONE,

    /** A round punch hole near the centre. */
    CENTER_HOLE,

    /** A wide, floating, pill-shaped cutout near the centre (dual camera, or an iPhone-style pill). */
    CENTER_PILL,

    /** A narrow notch joined to the top edge: teardrop, waterdrop or U shape. */
    NOTCH,

    /** A wide notch joined to the top edge. */
    WIDE_NOTCH,

    /** A punch hole or small pill near the left or right corner. */
    CORNER_HOLE,
}

enum class CutoutSide { CENTER, LEFT, RIGHT }

/** The classified top cutout. [sensor] is the area the Island must always keep covered. */
data class CutoutInfo(
    val kind: CutoutKind,
    val side: CutoutSide,
    val sensor: RectPx?,
    /** True when the sensor is joined to the top edge, so the Island grows out of the edge. */
    val attachedToTop: Boolean,
)

/** What the renderer wants to lay out. Widths are content hints in dp. */
data class LayoutRequest(
    val mode: IslandPresentation,
    val leadingDp: Float = IslandSizing.ICON_DP,
    val trailingDp: Float = IslandSizing.ICON_DP,
    /** Detached activities beside the pill, 0 to 2. */
    val bubbleCount: Int = 0,
    /** Height of the expanded or alert content below the sensor. */
    val bodyHeightDp: Float = 0f,
)

/**
 * A resolved layout in display pixels. The renderer animates between two of these; it never
 * computes positions itself.
 */
data class IslandLayout(
    val mode: IslandPresentation,
    /** False when the Island must not be drawn at all (hidden in landscape, idle without a pill). */
    val visible: Boolean,
    /** The black body. */
    val pill: RectPx,
    val topRadiusPx: Float,
    val bottomRadiusPx: Float,
    /** The sensor inside the body, or null. Content must not be placed over it. */
    val sensor: RectPx?,
    /** Compact content left of the sensor (or at the start when there is no sensor inside). */
    val leading: RectPx,
    /** Compact content right of the sensor. */
    val trailing: RectPx,
    /** Expanded and alert content area. Empty in compact modes. */
    val body: RectPx,
    /** Detached circles for the other visible activities. */
    val bubbles: List<RectPx>,
    val cutout: CutoutInfo,
    val density: Float,
) {
    /** Everything that can receive a touch or be drawn, for sizing the window. */
    val bounds: RectPx get() = bubbles.fold(pill) { acc, bubble -> acc.union(bubble) }
}

/** Size hints shared by the geometry and the renderer so both agree without measuring. */
object IslandSizing {
    const val ICON_DP = 22f
    const val MIN_PILL_HEIGHT_DP = 30f
    const val MAX_PILL_HEIGHT_DP = 44f
    const val SENSOR_PAD_DP = 5f
    const val END_PAD_DP = 9f
    const val SENSOR_GAP_DP = 7f
    const val BUBBLE_GAP_DP = 6f
    const val SCREEN_MARGIN_DP = 4f
    const val CARD_MARGIN_DP = 10f
    const val CARD_MAX_WIDTH_DP = 400f
    const val ALERT_MAX_WIDTH_DP = 368f
    const val CARD_RADIUS_DP = 34f
    const val CARD_PAD_DP = 14f
    const val IDLE_MIN_WIDTH_DP = 86f
    const val MIN_REGION_DP = 20f

    /** Width of the compact trailing element. */
    fun accessoryWidthDp(accessory: IslandAccessory): Float = when (accessory) {
        IslandAccessory.None -> 0f
        is IslandAccessory.Label -> (accessory.text.length * 7.2f + 2f).coerceIn(14f, 72f)
        is IslandAccessory.Countdown -> 46f
        is IslandAccessory.Stopwatch -> 46f
        is IslandAccessory.Frozen -> (accessory.text.length * 7.6f + 2f).coerceIn(30f, 62f)
        is IslandAccessory.Ring -> ICON_DP
        is IslandAccessory.Waveform -> 26f
        is IslandAccessory.Glyph -> ICON_DP
    }

    /** Height of the expanded card content for a template, excluding the band beside the sensor. */
    fun bodyHeightDp(content: IslandContent): Float {
        val actions = content.actions.isNotEmpty()
        return when (content.template) {
            IslandTemplate.MEDIA -> if (content.progress != null) 152f else 122f
            IslandTemplate.TIMER -> 84f
            IslandTemplate.CALL -> 84f
            IslandTemplate.PROGRESS -> if (actions) 126f else 76f
            IslandTemplate.STATUS -> if (actions) 112f else 62f
            IslandTemplate.MESSAGE -> if (actions) 122f else 72f
        }
    }

    /** Height of an alert banner's content. */
    fun alertHeightDp(content: IslandContent): Float = if (content.subtitle.isNullOrBlank()) 48f else 58f

    /** The layout request for a snapshot's current presentation. */
    fun request(
        mode: IslandPresentation,
        content: IslandContent?,
        bubbleCount: Int,
    ): LayoutRequest = when (mode) {
        IslandPresentation.IDLE -> LayoutRequest(mode)
        IslandPresentation.COMPACT, IslandPresentation.MULTIPLE -> LayoutRequest(
            mode = mode,
            leadingDp = ICON_DP,
            trailingDp = content?.let { accessoryWidthDp(it.accessory) } ?: ICON_DP,
            bubbleCount = bubbleCount.coerceIn(0, 2),
        )
        IslandPresentation.EXPANDED -> LayoutRequest(mode, bodyHeightDp = content?.let(::bodyHeightDp) ?: 72f)
        IslandPresentation.ALERT -> LayoutRequest(mode, bodyHeightDp = content?.let(::alertHeightDp) ?: 48f)
    }
}

/** The subset of settings that changes geometry. */
data class GeometryTuning(
    val placement: IslandPlacement = IslandPlacement.AUTO,
    val offsetXDp: Int = 0,
    val offsetYDp: Int = 0,
    val widthScale: Float = 1f,
    val heightScale: Float = 1f,
    val showIdlePill: Boolean = false,
    val hideInLandscape: Boolean = true,
) {
    companion object {
        fun from(settings: IslandSettings) = GeometryTuning(
            placement = settings.placement,
            offsetXDp = settings.offsetXDp,
            offsetYDp = settings.offsetYDp,
            widthScale = settings.widthScale,
            heightScale = settings.heightScale,
            showIdlePill = settings.showIdlePill,
            hideInLandscape = settings.hideInLandscape,
        )
    }
}

/**
 * Pure layout for every cutout shape. Given a display, the user's tuning and what needs to be
 * shown, it returns where the Island's body, content regions and bubbles go.
 *
 * The rules, in short:
 * - The body always keeps the sensor covered and never moves it.
 * - A centred sensor gets equal "ears" on both sides, like the reference. A corner sensor gets
 *   the body growing inward from it. No sensor gets a floating pill under the top edge.
 * - A sensor joined to the top edge gets a body that is also joined to the edge.
 * - Expanded cards and alerts are always centred on the screen and start at the body's top.
 */
object IslandGeometry {

    /** Finds and classifies the cutout the Island should wrap. */
    fun classify(display: DisplaySpec, placement: IslandPlacement = IslandPlacement.AUTO): CutoutInfo {
        val none = CutoutInfo(CutoutKind.NONE, CutoutSide.CENTER, null, attachedToTop = false)
        if (display.isLandscape) return none

        val width = display.widthPx.toFloat()
        val height = display.heightPx.toFloat()
        val topBand = max(display.statusBarHeightPx * 2f, height * 0.08f)
        val candidates = display.cutouts.filter { rect ->
            !rect.isEmpty && rect.top < topBand && rect.height < height * 0.2f && rect.bottom <= height * 0.25f
        }
        if (candidates.isEmpty()) return none

        // Dual sensors are sometimes reported as two rectangles. Merge neighbours; otherwise wrap
        // the one closest to the centre.
        val nearest = candidates.minBy { abs(it.centerX - width / 2f) }
        val joinGap = display.dp(28f)
        val bounding = candidates.fold(nearest) { acc, rect ->
            val gap = max(rect.left - acc.right, acc.left - rect.right)
            if (gap <= joinGap) acc.union(rect) else acc
        }

        val sensor = refineSensor(display, bounding)
        val attached = sensor.top <= display.dp(1.5f)
        val widthFraction = sensor.width / width
        val offCentre = abs(sensor.centerX - width / 2f) / width

        val side = when {
            offCentre <= 0.12f -> CutoutSide.CENTER
            sensor.centerX < width / 2f -> CutoutSide.LEFT
            else -> CutoutSide.RIGHT
        }
        if (side != CutoutSide.CENTER) {
            if (placement == IslandPlacement.CENTER) return none
            return CutoutInfo(CutoutKind.CORNER_HOLE, side, sensor, attached)
        }
        val kind = when {
            attached && widthFraction >= 0.30f -> CutoutKind.WIDE_NOTCH
            attached -> CutoutKind.NOTCH
            sensor.width >= sensor.height * 1.5f -> CutoutKind.CENTER_PILL
            else -> CutoutKind.CENTER_HOLE
        }
        return CutoutInfo(kind, side, sensor, attached)
    }

    /**
     * Bounding rectangles are often a coarse approximation that reaches up to the display edge even
     * for a floating punch hole. Prefer the cutout path when the platform has one; otherwise assume
     * a narrow, tall rectangle hides a round hole at its bottom.
     */
    private fun refineSensor(display: DisplaySpec, bounding: RectPx): RectPx {
        val path = display.cutoutPathBounds
        if (path != null && !path.isEmpty) {
            val slack = display.dp(8f)
            val plausible = path.left >= bounding.left - slack && path.right <= bounding.right + slack &&
                path.top >= bounding.top - slack && path.bottom <= bounding.bottom + slack &&
                path.width >= bounding.width * 0.3f
            if (plausible) return path
        }
        val narrow = bounding.width < display.widthPx * 0.2f
        if (narrow && bounding.top <= display.dp(1.5f) && bounding.height > bounding.width * 1.15f) {
            return RectPx(bounding.left, bounding.bottom - bounding.width, bounding.right, bounding.bottom)
        }
        return bounding
    }

    fun layout(display: DisplaySpec, tuning: GeometryTuning, request: LayoutRequest): IslandLayout {
        val cutout = classify(display, tuning.placement)
        val d = display.density
        val screenW = display.widthPx.toFloat()
        val margin = IslandSizing.SCREEN_MARGIN_DP * d
        val sensor = cutout.sensor
        val attached = cutout.attachedToTop

        // Vertical extent of the compact body, shared by every mode as the "home" row.
        val scaledMin = IslandSizing.MIN_PILL_HEIGHT_DP * d * tuning.heightScale
        val maxHeight = IslandSizing.MAX_PILL_HEIGHT_DP * d * max(1f, tuning.heightScale)
        val rowTop: Float
        val rowHeight: Float
        if (sensor == null) {
            rowHeight = scaledMin.coerceAtMost(maxHeight)
            val status = display.statusBarHeightPx.toFloat()
            rowTop = if (status > rowHeight + 2f * d) (status - rowHeight) / 2f + 1f * d else 6f * d
        } else if (attached) {
            rowHeight = max(sensor.bottom + 4f * d, scaledMin)
            rowTop = 0f
        } else {
            rowHeight = max(sensor.height + 2f * IslandSizing.SENSOR_PAD_DP * d, scaledMin).coerceAtMost(
                max(maxHeight, sensor.height + 2f * d),
            )
            rowTop = max(1f * d, sensor.centerY - rowHeight / 2f)
        }
        val offsetX = tuning.offsetXDp * d
        val offsetY = if (attached) 0f else tuning.offsetYDp * d
        val hidden = display.isLandscape && tuning.hideInLandscape

        fun finish(
            pill: RectPx,
            leading: RectPx = RectPx.Zero,
            trailing: RectPx = RectPx.Zero,
            body: RectPx = RectPx.Zero,
            bubbles: List<RectPx> = emptyList(),
            visible: Boolean = true,
            radius: Float? = null,
            shiftX: Boolean = true,
        ): IslandLayout {
            // The fine adjustment exists for displays that misreport their cutout, so it applies
            // even when a sensor was found. Cards stay centred and only follow it vertically.
            val dx = if (shiftX) offsetX else 0f
            val dy = offsetY
            val shifted = clampToScreen(pill.offset(dx, dy), display, margin, attached)
            val ddx = shifted.left - pill.left
            val ddy = shifted.top - pill.top
            val bottomRadius = radius ?: (shifted.height / 2f)
            return IslandLayout(
                mode = request.mode,
                visible = visible && !hidden,
                pill = shifted,
                topRadiusPx = if (attached) 0f else bottomRadius,
                bottomRadiusPx = bottomRadius,
                sensor = sensor,
                leading = leading.offset(ddx, ddy),
                trailing = trailing.offset(ddx, ddy),
                body = body.offset(ddx, ddy),
                bubbles = bubbles.map { it.offset(ddx, ddy) },
                cutout = cutout,
                density = d,
            )
        }

        return when (request.mode) {
            IslandPresentation.IDLE -> {
                val pill = idlePill(display, cutout, tuning, rowTop, rowHeight)
                finish(pill, visible = tuning.showIdlePill)
            }

            IslandPresentation.COMPACT, IslandPresentation.MULTIPLE -> {
                val compact = compactRow(display, cutout, tuning, request, rowTop, rowHeight)
                val bubbles = bubbles(display, cutout, compact.pill, request.bubbleCount)
                finish(compact.pill, compact.leading, compact.trailing, bubbles = bubbles)
            }

            IslandPresentation.EXPANDED, IslandPresentation.ALERT -> {
                val maxWidthDp = if (request.mode == IslandPresentation.ALERT) {
                    IslandSizing.ALERT_MAX_WIDTH_DP
                } else {
                    IslandSizing.CARD_MAX_WIDTH_DP
                }
                val cardWidth = min(screenW - 2f * IslandSizing.CARD_MARGIN_DP * d, maxWidthDp * d)
                val left = (screenW - cardWidth) / 2f
                val pad = IslandSizing.CARD_PAD_DP * d
                val top = rowTop
                val coversSensor = sensor != null && sensor.right > left && sensor.left < left + cardWidth
                val bodyTop = if (coversSensor) max(top + pad, sensor!!.bottom + 8f * d) else top + pad
                val bodyHeight = request.bodyHeightDp * d
                val pill = RectPx(left, top, left + cardWidth, bodyTop + bodyHeight + pad)
                val body = RectPx(left + pad, bodyTop, left + cardWidth - pad, bodyTop + bodyHeight)
                val radius = min(IslandSizing.CARD_RADIUS_DP * d, pill.height / 2f)
                finish(pill, body = body, radius = radius, shiftX = false)
            }
        }
    }

    private fun idlePill(
        display: DisplaySpec,
        cutout: CutoutInfo,
        tuning: GeometryTuning,
        rowTop: Float,
        rowHeight: Float,
    ): RectPx {
        val d = display.density
        val sensor = cutout.sensor
        val minWidth = IslandSizing.IDLE_MIN_WIDTH_DP * d * tuning.widthScale
        if (sensor == null) {
            val cx = display.widthPx / 2f
            return RectPx(cx - minWidth / 2f, rowTop, cx + minWidth / 2f, rowTop + rowHeight)
        }
        val half = when (cutout.kind) {
            CutoutKind.CORNER_HOLE -> max(sensor.width / 2f + 6f * d, rowHeight / 2f)
            CutoutKind.WIDE_NOTCH, CutoutKind.NOTCH -> sensor.width / 2f + 2f * d
            else -> max(sensor.width / 2f + 10f * d, minWidth / 2f)
        }
        return RectPx(sensor.centerX - half, rowTop, sensor.centerX + half, rowTop + rowHeight)
    }

    private class CompactRow(val pill: RectPx, val leading: RectPx, val trailing: RectPx)

    private fun compactRow(
        display: DisplaySpec,
        cutout: CutoutInfo,
        tuning: GeometryTuning,
        request: LayoutRequest,
        rowTop: Float,
        rowHeight: Float,
    ): CompactRow {
        val d = display.density
        val screenW = display.widthPx.toFloat()
        val margin = IslandSizing.SCREEN_MARGIN_DP * d
        val endPad = IslandSizing.END_PAD_DP * d
        val gap = IslandSizing.SENSOR_GAP_DP * d
        val minRegion = IslandSizing.MIN_REGION_DP * d
        val leadW = max(request.leadingDp, IslandSizing.MIN_REGION_DP) * d * tuning.widthScale
        val trailW = max(request.trailingDp, IslandSizing.MIN_REGION_DP) * d * tuning.widthScale
        val sensor = cutout.sensor
        val contentInset = min(4f * d, rowHeight * 0.14f)
        val cTop = rowTop + contentInset
        val cBottom = rowTop + rowHeight - contentInset

        if (sensor == null) {
            val mid = 14f * d
            val width = max(endPad + leadW + mid + trailW + endPad, IslandSizing.IDLE_MIN_WIDTH_DP * d)
            val left = (screenW - width) / 2f
            val pill = RectPx(left, rowTop, left + width, rowTop + rowHeight)
            return CompactRow(
                pill,
                RectPx(left + endPad, cTop, left + endPad + leadW, cBottom),
                RectPx(pill.right - endPad - trailW, cTop, pill.right - endPad, cBottom),
            )
        }

        when (cutout.side) {
            CutoutSide.CENTER -> {
                // Equal ears keep the body symmetrical around the sensor.
                var ear = max(leadW, trailW)
                val room = min(sensor.left - margin, screenW - margin - sensor.right) - gap - endPad
                if (room < minRegion) {
                    // The notch leaves no room beside it: hang the content row underneath.
                    val rowH = IslandSizing.MIN_PILL_HEIGHT_DP * d
                    val width = max(sensor.width, endPad + leadW + 14f * d + trailW + endPad)
                    val left = (sensor.centerX - width / 2f).coerceIn(margin, max(margin, screenW - margin - width))
                    val top = sensor.bottom
                    val pill = RectPx(left, rowTop, left + width, top + rowH)
                    val inset = 4f * d
                    return CompactRow(
                        pill,
                        RectPx(left + endPad, top + inset, left + endPad + leadW, top + rowH - inset),
                        RectPx(pill.right - endPad - trailW, top + inset, pill.right - endPad, top + rowH - inset),
                    )
                }
                ear = min(ear, room)
                val pill = RectPx(
                    sensor.left - gap - ear - endPad,
                    rowTop,
                    sensor.right + gap + ear + endPad,
                    rowTop + rowHeight,
                )
                val lead = min(leadW, ear)
                val trail = min(trailW, ear)
                return CompactRow(
                    pill,
                    // Content hugs the outer ends so it reads as leading and trailing.
                    RectPx(pill.left + endPad, cTop, pill.left + endPad + lead, cBottom),
                    RectPx(pill.right - endPad - trail, cTop, pill.right - endPad, cBottom),
                )
            }

            CutoutSide.LEFT -> {
                val sensorPad = max(6f * d, (rowHeight - sensor.height) / 2f)
                val left = max(margin, sensor.left - sensorPad)
                val leadLeft = sensor.right + gap
                val available = screenW - margin - endPad - leadLeft - gap
                val scale = if (leadW + trailW > available) max(0.3f, available / (leadW + trailW)) else 1f
                val lead = leadW * scale
                val trail = trailW * scale
                val trailLeft = leadLeft + lead + gap
                val pill = RectPx(left, rowTop, trailLeft + trail + endPad, rowTop + rowHeight)
                return CompactRow(
                    pill,
                    RectPx(leadLeft, cTop, leadLeft + lead, cBottom),
                    RectPx(trailLeft, cTop, trailLeft + trail, cBottom),
                )
            }

            CutoutSide.RIGHT -> {
                val sensorPad = max(6f * d, (rowHeight - sensor.height) / 2f)
                val right = min(screenW - margin, sensor.right + sensorPad)
                val trailRight = sensor.left - gap
                val available = trailRight - gap - endPad - margin
                val scale = if (leadW + trailW > available) max(0.3f, available / (leadW + trailW)) else 1f
                val lead = leadW * scale
                val trail = trailW * scale
                val leadRight = trailRight - trail - gap
                val pill = RectPx(leadRight - lead - endPad, rowTop, right, rowTop + rowHeight)
                return CompactRow(
                    pill,
                    RectPx(leadRight - lead, cTop, leadRight, cBottom),
                    RectPx(trailRight - trail, cTop, trailRight, cBottom),
                )
            }
        }
    }

    private fun bubbles(display: DisplaySpec, cutout: CutoutInfo, pill: RectPx, count: Int): List<RectPx> {
        if (count <= 0) return emptyList()
        val d = display.density
        val margin = IslandSizing.SCREEN_MARGIN_DP * d
        val gap = IslandSizing.BUBBLE_GAP_DP * d
        val size = min(pill.height, IslandSizing.MAX_PILL_HEIGHT_DP * d)
        val top = if (cutout.attachedToTop) max(2f * d, pill.bottom - size) else pill.centerY - size / 2f
        val screenW = display.widthPx.toFloat()
        var rightEdge = pill.right
        var leftEdge = pill.left
        val result = ArrayList<RectPx>(count)

        fun placeRight(): Boolean {
            if (rightEdge + gap + size > screenW - margin) return false
            result += RectPx(rightEdge + gap, top, rightEdge + gap + size, top + size)
            rightEdge += gap + size
            return true
        }

        fun placeLeft(): Boolean {
            if (leftEdge - gap - size < margin) return false
            result += RectPx(leftEdge - gap - size, top, leftEdge - gap, top + size)
            leftEdge -= gap + size
            return true
        }

        repeat(count.coerceAtMost(2)) { index ->
            // Centred bodies alternate sides; corner bodies stack inward.
            val preferRight = when (cutout.side) {
                CutoutSide.LEFT -> true
                CutoutSide.RIGHT -> false
                CutoutSide.CENTER -> index % 2 == 0
            }
            if (preferRight) placeRight() || placeLeft() else placeLeft() || placeRight()
        }
        return result
    }

    private fun clampToScreen(rect: RectPx, display: DisplaySpec, margin: Float, attached: Boolean): RectPx {
        var dx = 0f
        var dy = 0f
        val maxRight = display.widthPx - margin
        if (rect.width <= display.widthPx - 2f * margin) {
            if (rect.left < margin) dx = margin - rect.left
            if (rect.right > maxRight) dx = maxRight - rect.right
        }
        val minTop = if (attached) 0f else display.density
        if (rect.top < minTop) dy = minTop - rect.top
        if (rect.bottom + dy > display.heightPx) dy = display.heightPx - rect.bottom
        return if (dx == 0f && dy == 0f) rect else rect.offset(dx, dy)
    }
}
