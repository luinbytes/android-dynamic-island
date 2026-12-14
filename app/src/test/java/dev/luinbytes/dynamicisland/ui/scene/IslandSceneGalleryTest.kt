package dev.luinbytes.dynamicisland.ui.scene

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandAlert
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandProgress
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSnapshot
import dev.luinbytes.dynamicisland.geometry.DevicePresets
import dev.luinbytes.dynamicisland.geometry.DisplaySpec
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

/**
 * Renders every sample state on every kind of cutout to PNG, for looking at rather than for
 * asserting on. Off by default; run with `-Pisland.gallery` and open `build/island-gallery`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = WINDOW_QUALIFIERS, application = Application::class)
class IslandSceneGalleryTest {
    private val compose = sceneRule()

    @get:Rule
    val chain: RuleChain = compose.registered()

    private class Shot(
        val name: String,
        val snapshot: IslandSnapshot,
        val settings: IslandSettings = IslandSettings(),
        val locked: Boolean = false,
        val fontScale: Float = 1f,
    )

    private var display by mutableStateOf(DevicePresets.centerHole)
    private var shot by mutableStateOf(Shot("idle", IslandSamples.snapshot(SampleState.IDLE)))
    private var generation by mutableStateOf(0)

    private val presets = linkedMapOf(
        "centerHole" to DevicePresets.centerHole,
        "centerHoleCoarse" to DevicePresets.centerHoleCoarse,
        "smallCenterHole" to DevicePresets.smallCenterHole,
        "centerPill" to DevicePresets.centerPill,
        "leftHole" to DevicePresets.leftHole,
        "rightHole" to DevicePresets.rightHole,
        "rightPill" to DevicePresets.rightPill,
        "teardrop" to DevicePresets.teardrop,
        "wideNotch" to DevicePresets.wideNotch,
        "tallNotch" to DevicePresets.tallNotch,
        "noCutout" to DevicePresets.noCutout,
        "compactPhone" to DevicePresets.compactPhone,
        "foldableInner" to DevicePresets.foldableInner,
        "dualHoles" to DevicePresets.dualHoles,
    )

    private fun samples(): List<Shot> = SampleState.entries.map {
        Shot("a${it.ordinal.toString().padStart(2, '0')}-${it.name.lowercase()}", IslandSamples.snapshot(it), locked = it.locked)
    }

    private fun extras(): List<Shot> {
        fun card(name: String, content: dev.luinbytes.dynamicisland.core.IslandContent, locked: Boolean = false) =
            Shot(name, Cases.snapshot(IslandPresentation.EXPANDED, listOf(content)), locked = locked)
        fun pill(name: String, content: dev.luinbytes.dynamicisland.core.IslandContent) =
            Shot(name, Cases.snapshot(IslandPresentation.COMPACT, listOf(content)))
        return listOf(
            card("b0-progress", IslandSamples.download()),
            card("b1-progress-actions", Cases.downloadWithActions),
            card("b2-progress-unknown", Cases.indeterminate),
            card("b3-status", Cases.torch),
            card("b4-status-actions", Cases.torchWithActions),
            card("b5-message", Cases.message),
            card("b6-message-actions", Cases.messageWithActions),
            card("b7-message-locked", Cases.messageWithActions, locked = true),
            card("b8-call-incoming", Cases.incomingCall()),
            card("b9-media-artwork", Cases.mediaArtworkNoProgress()),
            card("c0-timer-paused", Cases.pausedTimer),
            Shot("c1-alert-two-lines", Cases.snapshot(IslandPresentation.ALERT, emptyList(), alert = Cases.messageAlert)),
            Shot(
                "c2-several-queued",
                Cases.snapshot(
                    IslandPresentation.MULTIPLE,
                    listOf(IslandSamples.call(), IslandSamples.media(), IslandSamples.download()),
                    queued = 2,
                ),
            ),
            Shot("c3-resting-pill", IslandSamples.snapshot(SampleState.IDLE), IslandSettings(showIdlePill = true)),
            pill("c4-pill-call", IslandSamples.call()),
            pill("c5-pill-ring", IslandSamples.download()),
            pill("c6-pill-label", IslandSamples.chargingAlert()),
            pill("c7-pill-paused", Cases.pausedTimer),
            pill("c8-pill-long-countdown", IslandSamples.timer().copy(accessory = IslandAccessory.Frozen("12:08:42"))),
            pill("c9-pill-spinner", IslandSamples.download().copy(accessory = IslandAccessory.Ring(IslandProgress.Indeterminate))),
            Shot("d0-glow-pill", IslandSamples.snapshot(SampleState.COMPACT_MEDIA), IslandSettings(accentGlow = true)),
            Shot("d1-glow-card", IslandSamples.snapshot(SampleState.EXPANDED_LIVE), IslandSettings(accentGlow = true)),
            Shot("d2-neutral-colours", IslandSamples.snapshot(SampleState.ALERT_MESSAGE), IslandSettings(matchPhoneColours = false)),
            card("d3-rich-notification", Cases.richNotification()),
            card("d4-rich-locked", Cases.richNotification().copy(sensitive = true), locked = true),
            card("d5-route", Cases.route()),
            card("d6-ride-search", Cases.rideSearch()),
            Shot("d7-alert-rich", Cases.snapshot(IslandPresentation.ALERT, emptyList(), alert = IslandAlert("case:rich", Cases.richNotification()))),
            Shot("d8-alert-torch", Cases.snapshot(IslandPresentation.ALERT, emptyList(), alert = IslandAlert("case:torch", Cases.torch))),
            Shot("e0-large-text-media", IslandSamples.snapshot(SampleState.EXPANDED_MEDIA), fontScale = 1.5f),
            Shot("e1-large-text-timer", Cases.snapshot(IslandPresentation.EXPANDED, listOf(Cases.pausedTimer)), fontScale = 1.5f),
            Shot("e2-large-text-message", Cases.snapshot(IslandPresentation.EXPANDED, listOf(Cases.messageWithActions)), fontScale = 1.5f),
            Shot("e3-large-text-progress", Cases.snapshot(IslandPresentation.EXPANDED, listOf(Cases.downloadWithActions)), fontScale = 1.5f),
            Shot("e4-large-text-alert", Cases.snapshot(IslandPresentation.ALERT, emptyList(), alert = Cases.messageAlert), fontScale = 1.5f),
            Shot("e5-large-text-pill", IslandSamples.snapshot(SampleState.COMPACT_TIMER), fontScale = 1.5f),
            Shot("e6-large-text-rich", Cases.snapshot(IslandPresentation.EXPANDED, listOf(Cases.richNotification())), fontScale = 1.5f),
            Shot("e7-large-text-live", IslandSamples.snapshot(SampleState.EXPANDED_LIVE), fontScale = 1.5f),
            Shot("e8-large-text-wing", IslandSamples.snapshot(SampleState.ALERT), fontScale = 1.5f),
            Shot("e9-large-text-locked", IslandSamples.snapshot(SampleState.ALERT_LOCKED), locked = true, fontScale = 1.5f),
            Shot("f0-small-text-message", IslandSamples.snapshot(SampleState.ALERT_MESSAGE), fontScale = 0.85f),
        )
    }

    @Test
    fun renderGallery() {
        assumeTrue("Pass -Pisland.gallery to render the gallery", System.getProperty("island.gallery") == "true")
        val out = File(System.getProperty("island.gallery.dir") ?: "build/island-gallery")
        out.deleteRecursively()
        out.mkdirs()
        val only = System.getProperty("island.gallery.only")?.split(',')?.filter { it.isNotBlank() }.orEmpty()

        compose.mainClock.autoAdvance = false
        compose.setContent {
            key(generation) { SceneFrame(display, shot.snapshot, shot.settings, RecordingActions(), shot.locked, fontScale = shot.fontScale) }
        }
        val extraPresets = setOf("centerHole", "centerPill", "leftHole", "rightPill", "teardrop", "wideNotch", "tallNotch", "noCutout", "compactPhone")
        for ((key, preset) in presets) {
            if (only.isNotEmpty() && key !in only) continue
            val shots = samples() + if (key in extraPresets) extras() else emptyList()
            for (next in shots) {
                display = preset
                shot = next
                generation++
                // Deliver the state change first; the paused clock alone does not.
                compose.waitForIdle()
                compose.mainClock.advanceTimeBy(2_400L)
                capture(preset, File(out, "$key--${next.name}.png"))
            }
        }
        if (only.isEmpty() || "motion" in only) renderMotion(out)
    }

    /** Frames from the middle of the main transitions, to check nothing jumps or spills. */
    private fun renderMotion(out: File) {
        val preset = DevicePresets.centerHole
        val steps = listOf(
            "m0-enter" to IslandSamples.snapshot(SampleState.COMPACT_MEDIA),
            "m1-expand" to IslandSamples.snapshot(SampleState.EXPANDED_MEDIA),
            "m2-switch" to IslandSamples.snapshot(SampleState.EXPANDED_TIMER),
            "m3-collapse" to IslandSamples.snapshot(SampleState.MULTIPLE),
            "m4-alert" to IslandSamples.snapshot(SampleState.ALERT),
            "m5-leave" to IslandSamples.snapshot(SampleState.IDLE),
        )
        display = preset
        shot = Shot("idle", IslandSamples.snapshot(SampleState.IDLE))
        generation++
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(1_000L)
        for ((name, snapshot) in steps) {
            shot = Shot(name, snapshot)
            compose.waitForIdle()
            var elapsed = 0L
            for (at in listOf(48L, 96L, 160L, 240L, 352L, 560L)) {
                compose.mainClock.advanceTimeBy(at - elapsed)
                elapsed = at
                capture(preset, File(out, "motion--$name-${at.toString().padStart(3, '0')}.png"))
            }
            compose.mainClock.advanceTimeBy(1_500L)
        }
    }

    private fun capture(display: DisplaySpec, file: File) {
        val width = display.widthPx
        val height = topAreaHeight(display)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        PixelCopy.request(compose.activity.window, Rect(0, 0, width, height), bitmap, { }, Handler(Looper.getMainLooper()))
        shadowOf(Looper.getMainLooper()).idle()
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
}
