package dev.luinbytes.dynamicisland.ui.scene

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.luinbytes.dynamicisland.core.BatteryStyle
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.geometry.DevicePresets
import dev.luinbytes.dynamicisland.statusbar.BarBattery
import dev.luinbytes.dynamicisland.statusbar.BarFacts
import dev.luinbytes.dynamicisland.statusbar.BatteryShape
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The pill's battery as each style draws it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = WINDOW_QUALIFIERS, application = Application::class)
class BatteryStylesSceneTest {
    private val compose = sceneRule()

    @get:Rule
    val chain: RuleChain = compose.registered()

    private fun picture(width: Int, height: Int): Bitmap {
        compose.waitForIdle()
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        PixelCopy.request(compose.activity.window, Rect(0, 0, width, height), bitmap, {}, Handler(Looper.getMainLooper()))
        shadowOf(Looper.getMainLooper()).idle()
        return bitmap
    }

    @Test
    fun everyStyleDrawsInsideTheRoomThePlanGivesIt() {
        val density = 2f
        val cellW = 78
        val cellH = 32
        val across = 12
        val pad = 6
        val cases = buildList {
            for (style in BatteryStyle.entries) for (percent in listOf(5, 36, 100)) for (charging in listOf(false, true)) for (numbered in listOf(true, false)) for (scale in listOf(1f, 1.15f)) {
                add(BarBattery(percent, charging, numbered = numbered, style = style) to scale)
            }
        }
        val drawn = IntArray(cases.size)
        compose.setContent {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                cases.forEachIndexed { index, (battery, scale) ->
                    CompositionLocalProvider(LocalDensity provides Density(density, scale)) {
                        Box(Modifier.offset((index % across * cellW + pad).dp, (index / across * cellH).dp).height(cellH.dp), Alignment.Center) {
                            BatteryMark(battery, Modifier.onGloballyPositioned { drawn[index] = it.size.width })
                        }
                    }
                }
            }
        }
        val shot = picture((across * cellW * density).toInt(), ((cases.size + across - 1) / across * cellH * density).toInt())
        cases.forEachIndexed { index, (battery, scale) ->
            val case = "$battery at $scale"
            val planned = BatteryShape.widthDp(battery, scale) * density
            assertEquals(case, planned, drawn[index].toFloat(), 1.5f)
            val left = (index % across * cellW * density).toInt()
            val top = (index / across * cellH * density).toInt()
            val ink = ArrayList<Pair<Int, Int>>()
            for (x in 0 until (cellW * density).toInt()) for (y in 0 until (cellH * density).toInt()) {
                val pixel = shot.getPixel(left + x, top + y)
                if (maxOf(pixel shr 16 and 0xFF, pixel shr 8 and 0xFF, pixel and 0xFF) > 40) ink += x to y
            }
            assertTrue("$case draws something", ink.isNotEmpty())
            val from = pad * density
            assertTrue("$case starts at ${ink.minOf { it.first }}", ink.minOf { it.first } >= from - 1f)
            assertTrue("$case ends at ${ink.maxOf { it.first }}, planned ${from + planned}", ink.maxOf { it.first } <= from + planned)
            val height = ink.maxOf { it.second } - ink.minOf { it.second } + 1
            assertTrue("$case is $height high", height <= 26 * density)
        }
    }

    @Test
    fun aScreenReaderHearsTheSameInEveryStyle() {
        var battery by mutableStateOf(BarBattery(36))
        compose.setContent {
            SceneFrame(DevicePresets.pixel9ProXl, IslandSamples.snapshot(SampleState.IDLE), IslandSettings(), RecordingActions(), backdrop = false, status = BarFacts("22:41", battery))
        }
        for (style in BatteryStyle.entries) for (numbered in listOf(true, false)) {
            battery = BarBattery(36, numbered = numbered, style = style)
            compose.waitForIdle()
            compose.onNodeWithContentDescription("Battery 36%").assertExists()
        }
    }

    /** For looking at. Run with `-Pisland.gallery` and open `build/island-status-bar/battery-styles.png`. */
    @Test
    fun renderStyles() {
        assumeTrue("Pass -Pisland.gallery to render the styles", System.getProperty("island.gallery") == "true")
        val states = listOf(
            "36%" to BarBattery(36),
            "50%" to BarBattery(50),
            "Low" to BarBattery(12),
            "Charging" to BarBattery(64, charging = true),
            "100%" to BarBattery(100),
            "No number" to BarBattery(36, numbered = false),
        )
        val density = 3f
        val head = TextStyle(Color(0xFFB8BCC8), 11.sp)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density, 1f)) {
                Column(Modifier.size(600.dp, 300.dp).background(Color(0xFF3A2F7A)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row {
                        Box(Modifier.width(80.dp))
                        for ((name, _) in states) BasicText(name, Modifier.width(84.dp), head)
                    }
                    for (style in BatteryStyle.entries) Row(verticalAlignment = Alignment.CenterVertically) {
                        BasicText(style.name.lowercase().replaceFirstChar(Char::uppercase), Modifier.width(80.dp), head)
                        for ((_, battery) in states) Box(Modifier.width(84.dp)) {
                            Row(
                                Modifier.background(Color.Black, CircleShape).height(36.dp).padding(horizontal = 11.dp),
                                Arrangement.spacedBy(5.dp),
                                Alignment.CenterVertically,
                            ) { BatteryMark(battery.copy(style = style)) }
                        }
                    }
                }
            }
        }
        val out = File("build/island-status-bar").apply { mkdirs() }
        File(out, "battery-styles.png").outputStream().use { picture(1800, 900).compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
