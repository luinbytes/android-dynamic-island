package dev.luinbytes.dynamicisland.geometry

import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandPalette
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandTemplate
import dev.luinbytes.dynamicisland.ui.scene.Cases
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A pill on its own that names its activity after the icon, such as the next calendar event. */
class PillLabelTest {
    private val plain = IslandContent(
        template = IslandTemplate.STATUS,
        icon = IslandIcon.Glyph(IslandGlyph.CALENDAR),
        accent = IslandPalette.CALENDAR,
        title = "Design standup",
        appLabel = "Calendar",
        accessory = IslandAccessory.Label("8 min"),
        sensitive = true,
    )
    private val named = plain.copy(pillLabel = "Design standup")

    private fun layout(display: DisplaySpec, presentation: IslandPresentation, content: IslandContent, locked: Boolean = false, other: IslandContent? = null) =
        IslandLayouts.target(Cases.snapshot(presentation, listOfNotNull(content, other)), display, IslandSettings(), locked, nowElapsedRealtime = 0L)

    @Test
    fun theNameWidensThePillOnEveryDisplayAndNeverCoversTheCamera() {
        for (display in DevicePresets.all) {
            val without = layout(display, IslandPresentation.COMPACT, plain)
            val with = layout(display, IslandPresentation.COMPACT, named)
            assertTrue(display.name, with.leading.width > without.leading.width)
            assertTrue(display.name, with.pill.left >= 0f && with.pill.right <= display.widthPx)
            val sensor = with.sensor ?: continue
            assertTrue("${display.name}: the name stays off the camera", with.leading.right <= sensor.left || with.leading.left >= sensor.right || with.leading.top >= sensor.bottom)
        }
    }

    @Test
    fun aLongNameIsCutAtItsLimitAndBesideBubblesThePillKeepsToItsIcon() {
        val display = DevicePresets.pixel9ProXl
        val long = named.copy(pillLabel = "Quarterly planning with the whole design and research team")
        val cut = IslandSizing.wingLeadingDp(long.pillLabel!!, 1f, IslandSizing.MAX_PILL_LABEL_DP)
        assertEquals(IslandSizing.ICON_DP + IslandSizing.WING_ICON_GAP_DP + IslandSizing.MAX_PILL_LABEL_DP, cut, 0.01f)
        assertTrue(layout(display, IslandPresentation.COMPACT, long).leading.width <= cut * display.density + 0.5f)

        val music = plain.copy(icon = IslandIcon.Glyph(IslandGlyph.MUSIC), pillLabel = null)
        assertEquals(
            layout(display, IslandPresentation.MULTIPLE, plain, other = music).leading.width,
            layout(display, IslandPresentation.MULTIPLE, named, other = music).leading.width,
            0.01f,
        )
    }

    @Test
    fun aLockedPhoneThatHidesTheNameLaysOutThePillWithoutIt() {
        for (display in DevicePresets.all) {
            assertEquals(
                display.name,
                layout(display, IslandPresentation.COMPACT, plain, locked = true).pill,
                layout(display, IslandPresentation.COMPACT, named, locked = true).pill,
            )
        }
    }
}
