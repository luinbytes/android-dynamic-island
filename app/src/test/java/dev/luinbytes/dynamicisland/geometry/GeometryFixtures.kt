package dev.luinbytes.dynamicisland.geometry

import dev.luinbytes.dynamicisland.core.IslandPlacement
import dev.luinbytes.dynamicisland.core.IslandPresentation
import java.util.Random

/** Displays, tunings and requests shared by the geometry tests. */
internal object GeometryFixtures {

    /** Half a physical pixel: float rounding at these magnitudes stays far below it. */
    const val EPS = 0.5f

    /** Tunings that leave the body where the geometry put it, so the sensor must stay covered. */
    val unshiftedTunings: List<GeometryTuning> = listOf(
        GeometryTuning(),
        GeometryTuning(placement = IslandPlacement.CENTER),
        GeometryTuning(showIdlePill = true),
        GeometryTuning(landscapeMode = dev.luinbytes.dynamicisland.core.LandscapeMode.FULL, showIdlePill = true),
        GeometryTuning(widthScale = 0.8f),
        GeometryTuning(widthScale = 1.4f),
        GeometryTuning(heightScale = 0.8f),
        GeometryTuning(heightScale = 1.4f),
        GeometryTuning(widthScale = 0.8f, heightScale = 1.4f, showIdlePill = true),
        GeometryTuning(widthScale = 1.4f, heightScale = 0.8f, landscapeMode = dev.luinbytes.dynamicisland.core.LandscapeMode.FULL),
        GeometryTuning(placement = IslandPlacement.CENTER, widthScale = 1.4f, heightScale = 1.4f, showIdlePill = true),
        GeometryTuning(balancedSides = false),
        GeometryTuning(balancedSides = false, widthScale = 1.4f, showIdlePill = true),
    )

    /** The fine adjustment, at its limits and in between. The user moved the body on purpose. */
    val shiftedTunings: List<GeometryTuning> = listOf(
        GeometryTuning(offsetXDp = 30),
        GeometryTuning(offsetYDp = 12, showIdlePill = true),
        GeometryTuning(offsetXDp = -200, offsetYDp = 200),
        GeometryTuning(offsetXDp = 200, offsetYDp = -40, landscapeMode = dev.luinbytes.dynamicisland.core.LandscapeMode.FULL),
        GeometryTuning(offsetXDp = -17, offsetYDp = 9, widthScale = 1.4f, heightScale = 1.4f),
    )

    val allTunings: List<GeometryTuning> = unshiftedTunings + shiftedTunings

    /** Every presentation with the content sizes the renderer really asks for. */
    val requests: List<LayoutRequest> = buildList {
        add(LayoutRequest(IslandPresentation.IDLE))
        val widths = listOf(14f, 20f, 23f, 36f, 46f, 62f, 96f)
        for (leading in listOf(20f, 22f, 46f, 72f)) {
            for (trailing in widths) {
                add(LayoutRequest(IslandPresentation.COMPACT, leadingDp = leading, trailingDp = trailing))
            }
        }
        // An activity with nothing on the trailing side.
        add(LayoutRequest(IslandPresentation.COMPACT, trailingDp = 0f))
        for (bubbleCount in 0..2) {
            for (trailing in widths) {
                add(LayoutRequest(IslandPresentation.MULTIPLE, trailingDp = trailing, bubbleCount = bubbleCount))
            }
        }
        // Cards hug their content: from a single line of text to a message with a bar and buttons.
        for (body in listOf(18f, 38f, 48f, 84f, 112f, 140f, 176f)) {
            add(LayoutRequest(IslandPresentation.EXPANDED, bodyHeightDp = body))
        }
        add(LayoutRequest(IslandPresentation.EXPANDED, bodyHeightDp = 48f, bottomPadDp = 8f))
        for (body in listOf(18f, 38f, 94f)) add(LayoutRequest(IslandPresentation.ALERT, bodyHeightDp = body))
        add(LayoutRequest(IslandPresentation.ALERT, bodyHeightDp = 94f, bottomPadDp = 6f))
        // Wings: a card or pop up with nothing under the camera row, from an icon to a long name.
        for (mode in listOf(IslandPresentation.EXPANDED, IslandPresentation.ALERT)) {
            for (leading in listOf(20f, 74f, 176f)) {
                for (trailing in listOf(0f, 28f, 96f)) add(LayoutRequest(mode, leadingDp = leading, trailingDp = trailing))
            }
        }
    }

    val portraitPresets: List<DisplaySpec> get() = DevicePresets.all

    val landscapePresets: List<DisplaySpec> get() = DevicePresets.all.map(DevicePresets::landscape)

    /**
     * Seeded, so a failure reproduces. Widths cover 480 to 2160 px and densities 1.5 to 4.0, with
     * the density capped so the display is at least 300 dp wide: no phone is narrower than that.
     */
    fun randomDisplays(count: Int = 600, seed: Long = 20_261_214L): List<DisplaySpec> {
        val random = Random(seed)
        fun range(from: Float, to: Float) = from + random.nextFloat() * (to - from)

        return List(count) { index ->
            val width = 480 + random.nextInt(2160 - 480 + 1)
            val density = min(range(1.5f, 4.0f), width / 300f)
            val height = (width * range(1.6f, 2.5f)).toInt()
            val statusBar = (range(24f, 54f) * density).toInt()
            val w = width.toFloat()
            fun dp(value: Float) = value * density

            var path: RectPx? = null
            val shape = index % 12
            val cutouts: List<RectPx> = when (shape) {
                // No cutout.
                0 -> emptyList()
                // Centred or slightly off-centre round hole.
                1, 2 -> {
                    val size = dp(range(16f, 34f))
                    val cx = w / 2f + (if (shape == 2) range(-0.11f, 0.11f) * w else 0f)
                    val top = dp(range(2f, 20f))
                    listOf(RectPx(cx - size / 2f, top, cx + size / 2f, top + size))
                }
                // Corner hole, sometimes hard against the edge of the screen.
                3, 4 -> {
                    val size = dp(range(16f, 36f))
                    val edge = if (random.nextInt(4) == 0) 0f else dp(range(0f, 40f))
                    val left = if (shape == 3) edge else w - edge - size
                    val top = dp(range(2f, 20f))
                    listOf(RectPx(left, top, left + size, top + size))
                }
                // Floating pill, anywhere.
                5 -> {
                    val height = dp(range(18f, 38f))
                    val pillWidth = dp(range(50f, 130f))
                    val left = range(0f, w - pillWidth)
                    val top = dp(range(2f, 16f))
                    listOf(RectPx(left, top, left + pillWidth, top + height))
                }
                // Notch joined to the top edge, from a teardrop to nearly the full width.
                6, 7 -> {
                    val notchWidth = if (shape == 6) dp(range(24f, 70f)) else w * range(0.3f, 0.97f)
                    val cx = w / 2f + range(-0.05f, 0.05f) * w
                    val left = (cx - notchWidth / 2f).coerceIn(0f, w - notchWidth)
                    listOf(RectPx(left, 0f, left + notchWidth, dp(range(18f, 52f))))
                }
                // Round hole reported as a coarse rectangle that reaches the top edge.
                8 -> {
                    val size = dp(range(18f, 32f))
                    val left = range(0f, w - size)
                    listOf(RectPx(left, 0f, left + size, size + dp(range(6f, 24f))))
                }
                // Two holes reported separately.
                9 -> {
                    val size = dp(range(18f, 30f))
                    val gap = dp(range(4f, 40f))
                    val left = range(0f, w - 2f * size - gap)
                    val top = dp(range(4f, 16f))
                    listOf(
                        RectPx(left, top, left + size, top + size),
                        RectPx(left + size + gap, top, left + 2f * size + gap, top + size),
                    )
                }
                // Anything at all near the top.
                else -> {
                    val rectWidth = range(dp(12f), w * 0.8f)
                    val left = range(0f, w - rectWidth)
                    val top = if (random.nextBoolean()) 0f else dp(range(0f, 20f))
                    listOf(RectPx(left, top, left + rectWidth, top + dp(range(12f, 50f))))
                }
            }
            // Half the precise shapes also come with the API 31 outline.
            if (cutouts.size == 1 && shape != 8 && random.nextBoolean()) path = cutouts[0]
            DisplaySpec(
                widthPx = width,
                heightPx = height,
                density = density,
                statusBarHeightPx = statusBar,
                cutouts = cutouts,
                cutoutPathBounds = path,
                name = "random #$index (shape $shape)",
            )
        }
    }

    private fun min(a: Float, b: Float) = if (a < b) a else b

    fun describe(display: DisplaySpec, tuning: GeometryTuning, request: LayoutRequest): String =
        "${display.name} ${display.widthPx}x${display.heightPx}@${display.density} cutouts=${display.cutouts} " +
            "path=${display.cutoutPathBounds} | $tuning | $request"
}
