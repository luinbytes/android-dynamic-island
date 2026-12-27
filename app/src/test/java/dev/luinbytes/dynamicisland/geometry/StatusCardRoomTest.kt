package dev.luinbytes.dynamicisland.geometry

import dev.luinbytes.dynamicisland.core.IslandAction
import dev.luinbytes.dynamicisland.core.IslandGlance
import dev.luinbytes.dynamicisland.core.IslandGlance.Controls
import dev.luinbytes.dynamicisland.core.IslandGlance.LineKind
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandLevel
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.statusbar.BarFacts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the status card leaves out on a short display while the controls of a switch are open. */
class StatusCardRoomTest {
    private fun sliders(count: Int) = Controls.Sliders((1..count).map { IslandGlance.Slider("s$it", "Bar $it", IslandLevel(3, 10)) })

    private val panels = mapOf(
        "torch" to sliders(1),
        "sound" to sliders(3),
        "networks" to Controls.Rows((1..4).map { IslandGlance.Row(IslandGlyph.WIFI, "Network $it", "Saved") }),
        "hint" to Controls.Rows(hint = "Bluetooth is off"),
        "focus" to Controls.Choices(listOf(IslandAction("on", "Until I turn it off"))),
    ).mapValues { (id, controls) -> IslandGlance.Panel(id, id, controls) }

    private fun card(panel: IslandGlance.Panel?, event: Boolean) = IslandGlance(
        date = "Sun 27 Dec",
        event = IslandGlance.Event("Standup", "10:30").takeIf { event },
        status = IslandGlance.Status(
            alarm = "07:30",
            lines = listOf(LineKind.BATTERY, LineKind.MOBILE, LineKind.HEADPHONES).map { IslandGlance.Line(it, it.name) },
            switches = (1..6).map { IslandAction("switch$it", "Switch $it") },
            bar = BarFacts(),
            panel = panel,
        ),
    )

    private fun plan(card: IslandGlance, room: Float = Float.MAX_VALUE, scale: Float = 1f, header: Float = Float.MAX_VALUE) = IslandCards.plan(
        card.source(1L).content,
        IslandPresentation.EXPANDED,
        bodyWidthDp = 360f,
        fontScale = scale,
        headerWidthDp = header,
        bodyRoomDp = room,
    )

    /** The lines that show, less the room of the open controls. */
    private fun CardPlan.told(): List<LineKind> =
        rows.filter { it.kind == CardRowKind.STATUS_LINE }.map { glance!!.lines[it.item].kind }.filter { it != LineKind.PANEL }

    private fun CardPlan.controlLines(): Int = rows.count { it.kind == CardRowKind.STATUS_LINE && glance!!.lines[it.item].kind == LineKind.PANEL }

    @Test
    fun theEventGivesWayFirstAndThenTheOthersFromTheBottomUp() {
        val card = card(panels.getValue("sound"), event = true)
        val seen = (600 downTo 100).map { plan(card, room = it.toFloat()).told() }.distinct()
        assertEquals(
            listOf(
                listOf(LineKind.EVENT, LineKind.BATTERY, LineKind.MOBILE, LineKind.HEADPHONES),
                listOf(LineKind.BATTERY, LineKind.MOBILE, LineKind.HEADPHONES),
                listOf(LineKind.BATTERY, LineKind.MOBILE),
                listOf(LineKind.BATTERY),
                emptyList(),
            ),
            seen,
        )
    }

    @Test
    fun itFitsItsRoomOrOnlyTheDateTheSwitchesAndTheControlsAreLeft() {
        for ((name, panel) in panels) for (event in listOf(false, true)) for (scale in listOf(1f, 1.15f)) for (header in listOf(Float.MAX_VALUE, 10f)) {
            val card = card(panel, event)
            for (room in 100..460 step 2) {
                val plan = plan(card, room.toFloat(), scale, header)
                val case = "$name event=$event scale=$scale header=$header room=$room body=${plan.bodyHeightDp}"
                assertTrue(case, plan.bodyHeightDp <= room + 0.5f || plan.told().isEmpty())
                assertEquals(case, panel.lines, plan.controlLines())
                assertEquals(case, 1, plan.rows.count { it.kind == CardRowKind.SWITCHES })
                assertEquals(case, "Sun 27 Dec", plan.label)
                assertEquals(case, header == 10f, plan.rows.first().kind == CardRowKind.LABEL)
                // The renderer plans from the height the card was given.
                assertEquals(case, plan.rows, plan(card, plan.bodyHeightDp, scale, header).rows)
            }
        }
    }

    @Test
    fun withNoControlsOpenNothingGivesWay() {
        for (event in listOf(false, true)) for (scale in listOf(1f, 1.15f)) {
            val card = card(panel = null, event = event)
            assertEquals(plan(card, scale = scale), plan(card, room = 60f, scale = scale))
        }
    }
}
