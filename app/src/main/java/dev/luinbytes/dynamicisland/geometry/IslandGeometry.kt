package dev.luinbytes.dynamicisland.geometry

import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandPlacement
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandTemplate
import kotlin.math.abs
import kotlin.math.hypot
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
    /**
     * A phone turned on its side: wider than tall and less than 600 dp tall.
     *
     * Tablets and unfolded foldables are wide in their natural orientation and have room for the
     * Island, so they never count, whichever way they are held. This is deliberate and it has two
     * consequences: their top cutout is still classified and wrapped when they are wide, and
     * [GeometryTuning.hideInLandscape] does not hide the Island on them. Anything that describes
     * that setting to the user should say it applies to phones.
     */
    val isLandscape: Boolean get() = widthPx > heightPx && heightPx / density < 600f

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
    /**
     * True when the sensor is joined to the top edge, so the Island grows out of the edge. Such a
     * body cannot be moved vertically: [GeometryTuning.offsetYDp] is ignored for it.
     */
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
    const val ATTACHED_RADIUS_DP = 20f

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
    /**
     * Moves a floating body down (or up). Ignored while the cutout is joined to the top edge,
     * because that body has to stay joined to it: check [CutoutInfo.attachedToTop] from
     * [IslandGeometry.classify] before offering this adjustment.
     */
    val offsetYDp: Int = 0,
    val widthScale: Float = 1f,
    /**
     * Scales the height of the compact body. The body never gets shorter than the sensor plus a
     * thin black edge, so on a display with a tall cutout the low end of the range has no effect.
     */
    val heightScale: Float = 1f,
    val showIdlePill: Boolean = false,
    /**
     * Hides the Island on a phone turned on its side. Follows [DisplaySpec.isLandscape], so it has
     * no effect on tablets and unfolded foldables.
     */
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

    /**
     * Finds and classifies the cutout the Island should wrap.
     *
     * With [IslandPlacement.CENTER] a camera in a corner is not wrapped, so this returns
     * [CutoutKind.NONE] for it. The camera is still there: classify with [IslandPlacement.AUTO] to
     * describe the display itself, as [layout] does to keep card content off the lens.
     */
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

        // The body keeps a margin to the screen edges, except where the sensor itself sits inside
        // that margin: covering the camera wins.
        val span = if (sensor == null) {
            Span(margin, screenW - margin)
        } else {
            Span(
                min(margin, max(0f, sensor.left)),
                max(screenW - margin, min(screenW, sensor.right)),
            )
        }

        // Vertical extent of the compact body, shared by every mode as the "home" row. The height
        // setting scales the whole row, not just its minimum, so it shows on every display. Around
        // a sensor the row keeps at least 1 dp of black past it however short it is asked to be.
        val minHeight = IslandSizing.MIN_PILL_HEIGHT_DP * d
        val maxHeight = IslandSizing.MAX_PILL_HEIGHT_DP * d
        val rowTop: Float
        val rowHeight: Float
        if (sensor == null) {
            rowHeight = (minHeight * tuning.heightScale).coerceAtMost(maxHeight * max(1f, tuning.heightScale))
            val status = display.statusBarHeightPx.toFloat()
            rowTop = if (status > rowHeight + 2f * d) (status - rowHeight) / 2f + 1f * d else 6f * d
        } else if (attached) {
            val natural = max(sensor.bottom + 4f * d, minHeight)
            rowHeight = max(natural * tuning.heightScale, sensor.bottom + 1f * d)
            rowTop = 0f
        } else {
            val natural = max(sensor.height + 2f * IslandSizing.SENSOR_PAD_DP * d, minHeight)
                .coerceAtMost(max(maxHeight, sensor.height + 2f * d))
            rowHeight = max(natural * tuning.heightScale, sensor.height + 2f * d)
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
            bubbleCount: Int = 0,
            visible: Boolean = true,
            radius: Float? = null,
            shiftX: Boolean = true,
            clearOf: RectPx? = sensor,
        ): IslandLayout {
            // The fine adjustment exists for displays that misreport their cutout, so it applies
            // even when a sensor was found. Cards stay centred and only follow it vertically.
            val dx = if (shiftX) offsetX else 0f
            val dy = offsetY
            val shifted = clampToScreen(pill.offset(dx, dy), display, span, attached, horizontal = shiftX)
            val ddx = shifted.left - pill.left
            val ddy = shifted.top - pill.top
            // A body joined to the edge reads as part of the notch, so it keeps a notch-like corner
            // instead of ballooning into a half circle.
            val natural = if (attached) IslandSizing.ATTACHED_RADIUS_DP * d else shifted.height / 2f
            var bottomRadius = min(radius ?: natural, shifted.height / 2f)
            if (!attached && clearOf != null) {
                bottomRadius = radiusClearOf(clearOf, shifted, bottomRadius, d)
            }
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
                // Placed against the body's final position, so a nudged body cannot push a bubble
                // off the screen.
                bubbles = bubbles(display, cutout, shifted, bubbleCount),
                cutout = cutout,
                density = d,
            )
        }

        return when (request.mode) {
            IslandPresentation.IDLE -> {
                val pill = idlePill(display, cutout, tuning, span, rowTop, rowHeight)
                finish(pill, visible = tuning.showIdlePill)
            }

            IslandPresentation.COMPACT, IslandPresentation.MULTIPLE -> {
                val wanted = request.bubbleCount.coerceIn(0, 2)
                var compact = compactRow(display, cutout, tuning, request, span, rowTop, rowHeight, tightEars = false)
                if (cutout.side == CutoutSide.CENTER && sensor != null && wanted > 0) {
                    // Equal ears look best, but when they leave no room for the other activities,
                    // fitting each ear to its own content frees space for them.
                    val roomy = bubbles(display, cutout, compact.pill, wanted).size
                    if (roomy < wanted) {
                        val tight = compactRow(display, cutout, tuning, request, span, rowTop, rowHeight, tightEars = true)
                        if (bubbles(display, cutout, tight.pill, wanted).size > roomy) compact = tight
                    }
                }
                finish(compact.pill, compact.leading, compact.trailing, bubbleCount = wanted, radius = compact.radius)
            }

            IslandPresentation.EXPANDED, IslandPresentation.ALERT -> {
                val maxWidthDp = if (request.mode == IslandPresentation.ALERT) {
                    IslandSizing.ALERT_MAX_WIDTH_DP
                } else {
                    IslandSizing.CARD_MAX_WIDTH_DP
                }
                val centre = screenW / 2f
                var half = min(screenW - 2f * IslandSizing.CARD_MARGIN_DP * d, maxWidthDp * d) / 2f
                val top = rowTop
                // Centre placement stops the pill from wrapping a corner camera, but a card is wide
                // enough to reach it anyway, so the card still has to know where the lens is.
                val camera = sensor ?: if (tuning.placement == IslandPlacement.CENTER) {
                    classify(display, IslandPlacement.AUTO).sensor?.takeIf { it.bottom > top }
                } else {
                    null
                }
                val coversSensor = camera != null && camera.right > centre - half && camera.left < centre + half
                if (coversSensor) {
                    // A sensor straddling the card's edge would peek out from under it. Widen the
                    // card, still centred, until the sensor is fully underneath, with a little
                    // black around it where the screen margin allows.
                    val reach = max(centre - camera!!.left, camera.right - centre)
                    if (reach > half) {
                        var padded = min(reach + 6f * d, centre - margin)
                        if (request.mode == IslandPresentation.ALERT) {
                            // An alert never outgrows the card it would expand into.
                            val cardHalf = min(screenW - 2f * IslandSizing.CARD_MARGIN_DP * d, IslandSizing.CARD_MAX_WIDTH_DP * d) / 2f
                            padded = min(padded, cardHalf)
                        }
                        half = min(centre, max(reach, padded))
                    }
                }
                val left = centre - half
                val right = centre + half
                val pad = IslandSizing.CARD_PAD_DP * d
                val bodyTop = if (coversSensor) max(top + pad, camera!!.bottom + 8f * d) else top + pad
                val bodyHeight = request.bodyHeightDp * d
                val pill = RectPx(left, top, right, bodyTop + bodyHeight + pad)
                val body = RectPx(left + pad, bodyTop, right - pad, bodyTop + bodyHeight)
                finish(pill, body = body, radius = IslandSizing.CARD_RADIUS_DP * d, shiftX = false, clearOf = camera)
            }
        }
    }

    /**
     * A camera tucked into the top corner of a card or a hanging row would bulge out past a
     * generous rounding even though its bounding box is covered. Tightens the radius until the
     * round end of the sensor sits inside the outline.
     */
    private fun radiusClearOf(sensor: RectPx, body: RectPx, radius: Float, d: Float): Float {
        // Half a pixel of slack: a card widened to end exactly at the sensor can round either way.
        val covered = sensor.left >= body.left - 0.5f && sensor.right <= body.right + 0.5f &&
            sensor.top >= body.top - 0.5f && sensor.bottom <= body.bottom + 0.5f
        if (!covered) return radius
        val r = min(sensor.width, sensor.height) / 2f
        val cy = if (sensor.width >= sensor.height) sensor.centerY else sensor.top + r
        val leftX = if (sensor.width >= sensor.height) sensor.left + r else sensor.centerX
        val rightX = if (sensor.width >= sensor.height) sensor.right - r else sensor.centerX

        fun clears(candidate: Float): Boolean {
            val ay = body.top + candidate
            if (cy >= ay) return true
            val leftArc = body.left + candidate
            val rightArc = body.right - candidate
            val leftFits = leftX >= leftArc || hypot(leftX - leftArc, cy - ay) + r <= candidate
            val rightFits = rightX <= rightArc || hypot(rightX - rightArc, cy - ay) + r <= candidate
            return leftFits && rightFits
        }

        var candidate = radius
        val floor = min(radius, 4f * d)
        while (candidate > floor && !clears(candidate)) candidate -= d
        return max(candidate, floor)
    }

    /** The horizontal range the body may occupy. */
    private class Span(val left: Float, val right: Float) {
        val width: Float get() = right - left
    }

    private fun idlePill(
        display: DisplaySpec,
        cutout: CutoutInfo,
        tuning: GeometryTuning,
        span: Span,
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
        // Never narrower than tall, so it always reads as a pill and not as a sliver.
        val half = when (cutout.kind) {
            CutoutKind.CORNER_HOLE -> max(sensor.width / 2f + 6f * d, rowHeight / 2f)
            CutoutKind.WIDE_NOTCH, CutoutKind.NOTCH -> max(sensor.width / 2f + 2f * d, rowHeight / 2f)
            else -> maxOf(sensor.width / 2f + 10f * d, minWidth / 2f, rowHeight / 2f)
        }
        // At a screen edge it slides inward only as far as the sensor allows, so the sensor stays
        // covered.
        val left = (sensor.centerX - half).coerceIn(span.left, max(span.left, span.right - 2f * half))
        return RectPx(left, rowTop, min(span.right, left + 2f * half), rowTop + rowHeight)
    }

    private class CompactRow(
        val pill: RectPx,
        val leading: RectPx,
        val trailing: RectPx,
        /** Corner radius, or null for a full capsule. */
        val radius: Float? = null,
    )

    /**
     * Shrinks the two content widths to share [available], never taking either below [floor]
     * while there is room for both.
     */
    private fun fit(lead: Float, trail: Float, available: Float, floor: Float): Pair<Float, Float> {
        if (lead + trail <= available) return lead to trail
        if (available <= 2f * floor) return available / 2f to available / 2f
        val scale = available / (lead + trail)
        val scaledLead = lead * scale
        val scaledTrail = trail * scale
        return when {
            scaledLead < floor -> floor to available - floor
            scaledTrail < floor -> available - floor to floor
            else -> scaledLead to scaledTrail
        }
    }

    private fun compactRow(
        display: DisplaySpec,
        cutout: CutoutInfo,
        tuning: GeometryTuning,
        request: LayoutRequest,
        span: Span,
        rowTop: Float,
        rowHeight: Float,
        tightEars: Boolean,
    ): CompactRow {
        val d = display.density
        val screenW = display.widthPx.toFloat()
        val margin = IslandSizing.SCREEN_MARGIN_DP * d
        val endPad = IslandSizing.END_PAD_DP * d
        val gap = IslandSizing.SENSOR_GAP_DP * d
        val minRegion = IslandSizing.MIN_REGION_DP * d
        val leadW = max(request.leadingDp, IslandSizing.MIN_REGION_DP) * d * tuning.widthScale
        val trailW = max(request.trailingDp, IslandSizing.MIN_REGION_DP) * d * tuning.widthScale
        // A narrower Island setting may take content below the usual minimum, but nothing else may.
        val floor = minRegion * min(1f, tuning.widthScale)
        val sensor = cutout.sensor
        val contentInset = min(4f * d, rowHeight * 0.14f)
        val cTop = rowTop + contentInset
        val cBottom = rowTop + rowHeight - contentInset
        val mid = 14f * d

        if (sensor == null) {
            val (lead, trail) = fit(leadW, trailW, span.width - 2f * endPad - mid, floor)
            val width = max(endPad + lead + mid + trail + endPad, IslandSizing.IDLE_MIN_WIDTH_DP * d)
                .coerceAtMost(span.width)
            val left = (screenW - width) / 2f
            val pill = RectPx(left, rowTop, left + width, rowTop + rowHeight)
            return CompactRow(
                pill,
                RectPx(left + endPad, cTop, left + endPad + lead, cBottom),
                RectPx(pill.right - endPad - trail, cTop, pill.right - endPad, cBottom),
            )
        }

        // The sensor leaves no usable room beside it: hang the content row underneath.
        fun underRow(): CompactRow {
            val rowH = IslandSizing.MIN_PILL_HEIGHT_DP * d
            val (lead, trail) = fit(leadW, trailW, span.width - 2f * endPad - mid, floor)
            val width = min(span.width, max(sensor.width, endPad + lead + mid + trail + endPad))
            val left = (sensor.centerX - width / 2f).coerceIn(span.left, max(span.left, span.right - width))
            val top = sensor.bottom
            val pill = RectPx(min(left, sensor.left), rowTop, max(left + width, sensor.right), top + rowH)
            val inset = 4f * d
            return CompactRow(
                pill,
                RectPx(pill.left + endPad, top + inset, pill.left + endPad + lead, top + rowH - inset),
                RectPx(pill.right - endPad - trail, top + inset, pill.right - endPad, top + rowH - inset),
                // A full capsule this tall would round the corners away from under the content.
                radius = rowH / 2f + 3f * d,
            )
        }

        when (cutout.side) {
            CutoutSide.CENTER -> {
                val room = min(sensor.left - margin, screenW - margin - sensor.right) - gap - endPad
                if (room < minRegion) return underRow()
                // Equal ears keep the body symmetrical around the sensor.
                val ear = min(max(leadW, trailW), room)
                val lead = min(leadW, ear)
                val trail = min(trailW, ear)
                val leftEar = if (tightEars) lead else ear
                val rightEar = if (tightEars) trail else ear
                val pill = RectPx(
                    sensor.left - gap - leftEar - endPad,
                    rowTop,
                    sensor.right + gap + rightEar + endPad,
                    rowTop + rowHeight,
                )
                return CompactRow(
                    pill,
                    // Content hugs the outer ends so it reads as leading and trailing.
                    RectPx(pill.left + endPad, cTop, pill.left + endPad + lead, cBottom),
                    RectPx(pill.right - endPad - trail, cTop, pill.right - endPad, cBottom),
                )
            }

            CutoutSide.LEFT -> {
                val sensorPad = max(6f * d, (rowHeight - sensor.height) / 2f)
                val left = max(span.left, sensor.left - sensorPad)
                val leadLeft = sensor.right + gap
                val available = screenW - margin - endPad - leadLeft - gap
                if (available < 2f * floor) return underRow()
                val (lead, trail) = fit(leadW, trailW, available, floor)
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
                val right = min(span.right, sensor.right + sensorPad)
                val trailRight = sensor.left - gap
                val available = trailRight - gap - endPad - margin
                if (available < 2f * floor) return underRow()
                val (lead, trail) = fit(leadW, trailW, available, floor)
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
        val wanted = count.coerceAtMost(2)
        val d = display.density
        // Beside a body joined to the edge, a bubble floats with a little air above and below.
        val fitting = if (cutout.attachedToTop) pill.height - 4f * d else pill.height
        val full = min(fitting, IslandSizing.MAX_PILL_HEIGHT_DP * d)
        val placed = placeBubbles(display, cutout, pill, wanted, full)
        // A smaller bubble is better than hiding that another activity is running.
        val small = IslandSizing.MIN_PILL_HEIGHT_DP * display.density
        if (placed.size == wanted || small >= full) return placed
        val reduced = placeBubbles(display, cutout, pill, wanted, small)
        return if (reduced.size > placed.size) reduced else placed
    }

    private fun placeBubbles(
        display: DisplaySpec,
        cutout: CutoutInfo,
        pill: RectPx,
        count: Int,
        size: Float,
    ): List<RectPx> {
        val d = display.density
        val margin = IslandSizing.SCREEN_MARGIN_DP * d
        val gap = IslandSizing.BUBBLE_GAP_DP * d
        val top = pill.centerY - size / 2f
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

        repeat(count) { index ->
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

    /**
     * Pulls a nudged body back onto the screen. Cards are built centred and inside the screen, so
     * they are only clamped vertically.
     */
    private fun clampToScreen(
        rect: RectPx,
        display: DisplaySpec,
        span: Span,
        attached: Boolean,
        horizontal: Boolean,
    ): RectPx {
        var dx = 0f
        var dy = 0f
        if (horizontal) {
            if (rect.right > span.right) dx = span.right - rect.right
            if (rect.left + dx < span.left) dx = span.left - rect.left
        }
        val minTop = if (attached) 0f else display.density
        if (rect.top < minTop) dy = minTop - rect.top
        if (rect.bottom + dy > display.heightPx) dy = display.heightPx - rect.bottom
        return if (dx == 0f && dy == 0f) rect else rect.offset(dx, dy)
    }
}
