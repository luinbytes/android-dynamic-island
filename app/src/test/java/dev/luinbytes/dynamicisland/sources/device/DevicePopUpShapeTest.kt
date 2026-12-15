package dev.luinbytes.dynamicisland.sources.device

import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandAlert
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandSelectionOrigin
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSnapshot
import dev.luinbytes.dynamicisland.core.IslandStateEngine
import dev.luinbytes.dynamicisland.geometry.CardRowKind
import dev.luinbytes.dynamicisland.geometry.CutoutSide
import dev.luinbytes.dynamicisland.geometry.DevicePresets
import dev.luinbytes.dynamicisland.geometry.IslandCards
import dev.luinbytes.dynamicisland.geometry.IslandGeometry
import dev.luinbytes.dynamicisland.geometry.IslandLayouts
import dev.luinbytes.dynamicisland.geometry.PlatformTextWidth
import dev.luinbytes.dynamicisland.geometry.IslandSizing
import dev.luinbytes.dynamicisland.geometry.GeometryTuning
import dev.luinbytes.dynamicisland.ui.scene.IslandSamples
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The phone's own pop ups, as [DeviceAlertPolicy] words them, against the rules for a pop up:
 * one line beside the camera, the value kept, and the same width on both sides of a centred camera.
 */
class DevicePopUpShapeTest {
    private val eras = listOf(false, true)

    private fun snapshot(alert: IslandAlert) = IslandSnapshot(
        version = 1L,
        policyVersion = IslandStateEngine.POLICY_VERSION,
        sourcesById = emptyMap(),
        visibleIds = emptyList(),
        selectedId = null,
        selectionOrigin = IslandSelectionOrigin.AUTOMATIC,
        presentation = IslandPresentation.ALERT,
        expandedSourceId = null,
        alert = alert,
        queuedCount = 0,
    )

    @Test
    fun theSamplesHoldEveryPopUpThePolicyCanRaiseInBothWordings() {
        val expected = setOf(
            "airplane-on", "airplane-off", "saver-on", "saver-off", "wifi-off", "wifi-on", "bluetooth-on", "bluetooth-off",
            "focus-on", "focus-alarms", "focus-silence", "focus-off", "ringer-vibrate", "ringer-silent", "ringer-ring",
            "charging", "not-charging", "low-battery", "full",
        )
        for (era in eras) {
            val popUps = IslandSamples.devicePopUps(modesEra = era)
            assertEquals(expected, popUps.keys)
            // Re pinned: "Mode" became "Modes", and the two Do Not Disturb levels keep their name.
            assertEquals(if (era) "Modes" else "Do Not Disturb", popUps.getValue("focus-on").content.title)
            assertEquals("Do Not Disturb", popUps.getValue("focus-silence").content.title)
            assertEquals("Do Not Disturb", popUps.getValue("focus-alarms").content.title)
            assertEquals("Not charging", popUps.getValue("not-charging").content.title)
        }
    }

    @Test
    fun everyDevicePopUpIsOneLineBesideTheCameraAndKeepsItsValue() {
        for (era in eras) {
            for ((name, alert) in IslandSamples.devicePopUps(modesEra = era)) {
                val content = alert.content
                val plan = IslandCards.plan(content, IslandPresentation.ALERT, 300f)
                assertTrue("$name is a wing", plan.isWing)
                assertEquals("$name names itself left of the camera", content.title, plan.label)
                assertNull("$name has nothing under the camera row", plan.text)
                // The value is the label, or the second line lifted beside the camera.
                val said = (content.accessory as? IslandAccessory.Label)?.text ?: content.subtitle
                val value = said?.let { IslandAccessory.Label(it) } ?: IslandAccessory.None
                assertEquals("$name keeps its value", value, plan.value)
                // Re pinned: the ringer was the one word case, with nothing on the far side of
                // the camera. Every device pop up carries a value now.
                assertTrue("$name has a value", plan.value != IslandAccessory.None)
            }
        }
    }

    @Test
    fun withBalancedSidesEveryDevicePopUpIsCentredOnACentredCameraAndStaysOnScreen() {
        var checked = 0
        val failures = ArrayList<String>()
        for (preset in DevicePresets.all) {
            val cutout = IslandGeometry.classify(preset)
            val camera = cutout.sensor
            for (fontScale in listOf(0.85f, 1f, 1.15f, 1.5f)) {
                val display = preset.copy(fontScale = fontScale)
                for (era in eras) {
                    for ((name, alert) in IslandSamples.devicePopUps(modesEra = era)) {
                        val state = snapshot(alert)
                        val pill = IslandLayouts.target(state, display, IslandSettings(), nowElapsedRealtime = 0L).pill
                        val where = "${preset.name} at $fontScale, $name"
                        if (pill.left < -0.5f || pill.right > display.widthPx + 0.5f) failures += "$where leaves the screen: ${pill.left}..${pill.right}"
                        if (camera == null || cutout.side != CutoutSide.CENTER) continue
                        checked++
                        if (abs(pill.centerX - camera.centerX) > 1f) {
                            failures += "$where: ${camera.centerX - pill.left}px left and ${pill.right - camera.centerX}px right of the camera"
                        }
                        // Hugging is never wider than balanced.
                        val hugging = IslandLayouts.target(state, display, IslandSettings(balancedSides = false), nowElapsedRealtime = 0L).pill
                        if (hugging.width > pill.width + 0.5f) failures += "$where is wider hugging than balanced"
                    }
                }
            }
        }
        assertTrue("nothing was checked", checked > 500)
        assertTrue("${failures.size} of $checked:\n" + failures.take(12).joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun theChargingCardSaysThePercentageOnceWithTheTimeLeftUnderTheNameAndThePadInTheHeader() {
        val plan = IslandCards.plan(IslandSamples.chargingCard(), IslandPresentation.EXPANDED, 300f)
        assertEquals("Charging", plan.label)
        assertEquals("Wireless", plan.note)
        assertEquals(IslandAccessory.Label("62%"), plan.value)
        assertNull("the header already carries the name", plan.title)
        assertEquals("Full in 43 min", plan.text)
        assertEquals(listOf(CardRowKind.TEXT, CardRowKind.PROGRESS), plan.rows.map { it.kind })

        // Holding its charge: no time until full, so the bar is all there is under the header.
        val holding = IslandCards.plan(IslandSamples.holdingCard(), IslandPresentation.EXPANDED, 300f)
        assertEquals("Not charging", holding.label)
        assertEquals(IslandAccessory.Label("80%"), holding.value)
        assertNull(holding.text)
        assertEquals(listOf(CardRowKind.PROGRESS), holding.rows.map { it.kind })
    }

    @Test
    fun aNameThatWouldLoseAWordBesideACentredCameraGetsTheRowUnderIt() {
        var under = 0
        var beside = 0
        val failures = ArrayList<String>()
        for (preset in DevicePresets.all) {
            val cutout = IslandGeometry.classify(preset)
            val camera = cutout.sensor ?: continue
            if (cutout.side != CutoutSide.CENTER) continue
            for (fontScale in listOf(1f, 1.15f, 1.3f)) {
                val display = preset.copy(fontScale = fontScale)
                val d = display.density
                for (era in eras) {
                    for ((name, alert) in IslandSamples.devicePopUps(modesEra = era)) {
                        val layout = IslandLayouts.target(snapshot(alert), display, IslandSettings(), nowElapsedRealtime = 0L)
                        val request = IslandSizing.request(
                            mode = IslandPresentation.ALERT,
                            content = alert.content,
                            bubbleCount = 0,
                            bodyWidthDp = IslandGeometry.cardBodyWidthDp(display, GeometryTuning.from(IslandSettings()), IslandPresentation.ALERT),
                            fontScale = fontScale,
                            nowElapsedRealtime = 0L,
                            measure = PlatformTextWidth.at(d),
                        )
                        if (!request.isWing) continue
                        val where = "${preset.name} at $fontScale, $name"
                        val below = layout.leading.top >= camera.bottom - 0.5f
                        if (below) under++ else beside++
                        // Beside the camera the name has every dp it asked for. Under it, it has
                        // the row to itself and loses only what the screen cannot give.
                        if (!below && layout.leading.width < request.leadingDp * d - 1f) {
                            failures += "$where: ${layout.leading.width / d} dp beside the camera for ${request.leadingDp} dp of name"
                        }
                        if (below && layout.leading.width < request.leadingDp * d - 1f && layout.pill.width < display.widthPx * 0.6f) {
                            failures += "$where: cut under the camera with screen to spare"
                        }
                    }
                }
            }
        }
        assertTrue("some names fit beside the camera", beside > 100)
        assertTrue("and some had to go under it", under > 0)
        assertTrue("${failures.size}:\n" + failures.take(12).joinToString("\n"), failures.isEmpty())
    }
}
