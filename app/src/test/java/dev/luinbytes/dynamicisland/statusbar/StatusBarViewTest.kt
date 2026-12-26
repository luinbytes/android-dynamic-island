package dev.luinbytes.dynamicisland.statusbar

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.geometry.DevicePresets
import dev.luinbytes.dynamicisland.geometry.IslandLayout
import dev.luinbytes.dynamicisland.geometry.IslandLayouts
import dev.luinbytes.dynamicisland.ui.scene.IslandSamples
import dev.luinbytes.dynamicisland.ui.scene.SampleState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Island's own status bar, drawn on a Pixel 9 Pro XL around what the Island shows. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class)
class StatusBarViewTest {
    private val display = DevicePresets.pixel9ProXl

    private val icon = Bitmap.createBitmap(45, 45, Bitmap.Config.ARGB_8888).also {
        Canvas(it).drawRoundRect(4f, 4f, 41f, 41f, 14f, 14f, Paint().apply { color = Color.RED })
    }
    private val facts = BarFacts(
        time = "22:41",
        battery = BarBattery(30, charging = true),
        signal = 4,
        network = "5G+",
        bluetooth = true,
        ringer = BarRinger.VIBRATE,
        icons = List(9) { icon },
    )

    private fun island(sample: SampleState): IslandLayout =
        IslandLayouts.target(IslandSamples.snapshot(sample), display, IslandSettings(), nowElapsedRealtime = 0L)

    private fun draw(facts: BarFacts, island: IslandLayout?, darkIcons: Boolean = false): Bitmap {
        val view = StatusBarView(RuntimeEnvironment.getApplication())
        view.show(facts, StatusBarReplacement.placeOn(display, island), darkIcons)
        val bitmap = Bitmap.createBitmap(display.widthPx, display.statusBarHeightPx, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        return bitmap
    }

    private fun Bitmap.inked(from: Int, to: Int): Boolean =
        (from until to).any { x -> (0 until height).any { y -> Color.alpha(getPixel(x, y)) > 0 } }

    @Test
    fun nothingIsDrawnUnderTheIslandOrTheCamera() {
        for (sample in listOf(SampleState.IDLE, SampleState.COMPACT_MEDIA, SampleState.MULTIPLE, SampleState.ALERT, SampleState.EXPANDED_MEDIA)) {
            val island = island(sample)
            val bounds = if (island.visible) island.bounds else island.cutout.sensor!!
            assertTrue(sample.name, !draw(facts, island).inked(bounds.left.toInt().coerceAtLeast(0), bounds.right.toInt().coerceAtMost(display.widthPx)))
        }
    }

    @Test
    fun aSmallIslandLeavesTheClockAndTheBattery() {
        val island = island(SampleState.COMPACT_MEDIA)
        val bar = draw(facts, island)
        assertTrue(bar.inked(0, island.bounds.left.toInt()))
        assertTrue(bar.inked(island.bounds.right.toInt(), display.widthPx))
    }

    @Test
    fun theBarHasNoBackground() {
        val bar = draw(facts, null)
        assertEquals(0, Color.alpha(bar.getPixel(2, bar.height / 2)))
        assertEquals(0, Color.alpha(bar.getPixel(display.widthPx / 2, 2)))
    }

    @Test
    fun iconsTakeTheColourTheAppAsksFor() {
        fun colours(bitmap: Bitmap) = buildSet {
            for (x in 0 until display.widthPx / 3) for (y in 0 until bitmap.height) {
                bitmap.getPixel(x, y).takeIf { Color.alpha(it) > 200 }?.let { add(Color.red(it) > 127) }
            }
        }
        assertEquals(setOf(true), colours(draw(facts, null)))
        assertEquals(setOf(false), colours(draw(facts, null, darkIcons = true)))
    }

    /** For looking at. Run with `-Pisland.gallery` and open `build/island-status-bar/bars.png`. */
    @Test
    fun renderBars() {
        assumeTrue("Pass -Pisland.gallery to render the bars", System.getProperty("island.gallery") == "true")
        val variants = listOf(
            Triple(facts, SampleState.IDLE, false),
            Triple(facts, SampleState.COMPACT_MEDIA, false),
            Triple(facts, SampleState.COMPACT_MEDIA, true),
            Triple(facts, SampleState.MULTIPLE, false),
            Triple(facts, SampleState.ALERT, false),
            Triple(
                BarFacts("9:05", BarBattery(12), wifi = 3, signal = 2, airplane = false, alarm = true, doNotDisturb = true, ringer = BarRinger.SILENT, vpn = true, icons = List(2) { icon }),
                SampleState.IDLE,
                true,
            ),
            Triple(BarFacts("9:05", BarBattery(64, saver = true), wifi = 1, airplane = true), SampleState.COMPACT_TIMER, false),
            Triple(BarFacts("9:05", BarBattery(64), wifi = 4, signal = 1), SampleState.COMPACT_TIMER, true),
        )
        val row = display.statusBarHeightPx + 12
        val sheet = Bitmap.createBitmap(display.widthPx, row * variants.size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        variants.forEachIndexed { index, (facts, sample, dark) ->
            canvas.save()
            canvas.translate(0f, (index * row).toFloat())
            canvas.clipRect(0, 0, display.widthPx, row - 12)
            canvas.drawColor(if (dark) Color.rgb(0xF3, 0xE8, 0xEE) else Color.rgb(0x20, 0x28, 0x38))
            val island = island(sample)
            canvas.drawBitmap(draw(facts, island, dark), 0f, 0f, null)
            val black = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
            val bodies = if (island.visible) listOf(island.pill) + island.bubbles else listOfNotNull(island.cutout.sensor)
            for (body in bodies) canvas.drawRoundRect(body.left, body.top, body.right, body.bottom, body.height / 2, body.height / 2, black)
            canvas.restore()
        }
        val out = File("build/island-status-bar").apply { mkdirs() }
        File(out, "bars.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
