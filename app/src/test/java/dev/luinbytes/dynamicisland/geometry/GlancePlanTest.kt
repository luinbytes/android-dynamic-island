package dev.luinbytes.dynamicisland.geometry

import dev.luinbytes.dynamicisland.core.IslandGlance
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandSelectionOrigin
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSnapshot
import dev.luinbytes.dynamicisland.core.IslandStateEngine
import dev.luinbytes.dynamicisland.core.PRIVATE_EVENT_TITLE
import dev.luinbytes.dynamicisland.core.forDisplay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the pull down glance card holds, and how small it is on every display. */
class GlancePlanTest {
    private val phone = IslandGlance.Battery(IslandGlance.Device.PHONE, 82)
    private val buds = IslandGlance.Battery(IslandGlance.Device.HEADPHONES, 60)
    private val glance = IslandGlance("Mon 21 Dec", IslandGlance.Event("Standup", "10:30"), listOf(phone, buds))

    private fun plan(of: IslandGlance, fontScale: Float = 1f) =
        IslandCards.plan(of.source(1L).content, IslandPresentation.EXPANDED, IslandSizing.CARD_MAX_WIDTH_DP, fontScale)

    @Test
    fun theDateAndTheEventThenTheBatteriesUnderAHairline() {
        val plan = plan(glance)
        assertEquals(listOf(CardRowKind.DAY, CardRowKind.RULE, CardRowKind.BATTERIES), plan.rows.map { it.kind })
        assertEquals("Mon 21 Dec", plan.title)
        assertEquals("Standup at 10:30", plan.text)
        assertEquals("the camera row says nothing", "", plan.label)
        assertEquals(glance, plan.glance)
    }

    @Test
    fun withNothingButTheDateItIsOneLine() {
        val plan = plan(IslandGlance("Mon 21 Dec"))
        assertEquals(listOf(CardRowKind.DAY), plan.rows.map { it.kind })
        assertNull(plan.text)
        assertEquals(IslandSizing.TITLE_LINE_SP, plan.rows.single().heightDp)
    }

    @Test
    fun largerTextGetsTallerRows() {
        assertTrue(plan(glance, 1.15f).bodyHeightDp > plan(glance).bodyHeightDp)
    }

    @Test
    fun aLockedPhoneSaysOnlyWhenAPrivateEventStarts() {
        val private = glance.copy(event = IslandGlance.Event("Doctor", "16:00", private = true))
        val content = private.source(1L).content.forDisplay(locked = true)
        val plan = IslandCards.plan(content, IslandPresentation.EXPANDED, IslandSizing.CARD_MAX_WIDTH_DP)
        assertEquals("$PRIVATE_EVENT_TITLE at 16:00", plan.text)
    }

    @Test
    fun itIsAsSmallAsItsLongestLineAndNeverSmallerThanItsLeast() {
        val short = IslandCards.hug(plan(glance), glance.source(1L).content)!!
        assertEquals(IslandCards.GLANCE_MIN_BODY_DP, short.bodyDp)
        assertEquals("nothing beside the camera", 0f, short.leadingDp + short.trailingDp)

        val long = glance.copy(event = IslandGlance.Event("Quarterly planning with the design team", "14:00"))
        val wide = IslandCards.hug(plan(long), long.source(1L).content)!!
        assertTrue(wide.bodyDp > IslandCards.GLANCE_MIN_BODY_DP)
    }

    @Test
    fun onEveryDisplayItCoversTheCameraAndIsNarrowerThanACard() {
        for (display in GeometryFixtures.portraitPresets) {
            val tuning = GeometryTuning()
            val content = glance.source(1L).content
            val request = IslandSizing.request(
                IslandPresentation.EXPANDED,
                content,
                0,
                bodyWidthDp = IslandGeometry.cardBodyWidthDp(display, tuning, IslandPresentation.EXPANDED),
                headerWidthDp = IslandGeometry.cardHeaderWidthDp(display, tuning, IslandPresentation.EXPANDED),
            )
            assertTrue("${display.name} hugs", request.hugWidthDp >= IslandCards.GLANCE_MIN_BODY_DP)
            val layout = IslandGeometry.layout(display, tuning, request)
            val card = IslandGeometry.layout(display, tuning, request.copy(hugWidthDp = 0f))
            assertTrue("${display.name} is narrower than a card", layout.pill.width <= card.pill.width + GeometryFixtures.EPS)
            assertTrue(
                "${display.name} body holds its rows",
                layout.body.width / layout.density >= IslandCards.GLANCE_MIN_BODY_DP - GeometryFixtures.EPS,
            )
            IslandGeometry.classify(display).sensor?.let { sensor ->
                assertTrue("${display.name} covers the camera", layout.pill.left <= sensor.left && layout.pill.right >= sensor.right)
            }
        }
    }

    @Test
    fun theCameraAnswersAtRestOnlyWithAGlanceToOpenOrSomethingHidden() {
        val display = DevicePresets.centerHole
        val settings = IslandSettings()
        fun answers(snapshot: IslandSnapshot, with: IslandSettings = settings, on: DisplaySpec = display) =
            IslandLayouts.restsAnswering(
                snapshot,
                IslandLayouts.target(snapshot, on, with),
                IslandLayouts.reach(snapshot, on, with),
            )
        val empty = IslandSnapshot(
            1L, IslandStateEngine.POLICY_VERSION, emptyMap(), emptyList(), null,
            IslandSelectionOrigin.AUTOMATIC, IslandPresentation.IDLE, null, null, 0,
        )
        assertFalse("nothing to answer with", answers(empty))
        val ready = empty.copy(glance = glance.source(1L))
        assertTrue("no pill is drawn, and still the camera answers", answers(ready))
        assertTrue(answers(ready, settings.copy(showIdlePill = true)))
        assertFalse("the open glance is a card, not the camera", answers(ready.pulledOpen(locked = false)!!))
        assertFalse("turned on its side the Island hides", answers(ready, on = DevicePresets.landscape(display)))
    }
}
