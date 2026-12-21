package dev.luinbytes.dynamicisland.geometry

import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.forDisplay
import dev.luinbytes.dynamicisland.ui.scene.Cases
import dev.luinbytes.dynamicisland.ui.scene.IslandSamples
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** How big the unread stack is: its faces on a pill, and its card. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UnreadStackPlanTest {
    private val display = DevicePresets.centerHole
    private val five = IslandSamples.unreadStack("Mia", "Jordan", "Sam", "Alex", "Priya")
    private val three = IslandSamples.unreadStack()

    @Test
    fun upToThreeFacesThenACount() {
        assertEquals(0f, IslandSizing.unreadFacesDp(0), 0f)
        assertEquals(IslandSizing.ICON_DP, IslandSizing.unreadFacesDp(1), 0f)
        assertEquals(IslandSizing.ICON_DP + 2 * IslandSizing.FACE_STEP_DP, IslandSizing.unreadFacesDp(3), 0f)
        assertTrue("+2 takes room after the third face", IslandSizing.unreadFacesDp(5) > IslandSizing.unreadFacesDp(3) + IslandSizing.FACE_COUNT_GAP_DP)
    }

    @Test
    fun theFacesWidenTheFarSideOfTheMusicPill() {
        val music = Cases.snapshot(IslandPresentation.COMPACT, listOf(IslandSamples.media()))
        val alone = IslandLayouts.target(music, display, IslandSettings()).trailing.width / display.density
        val beside = IslandLayouts.target(IslandSamples.withUnread(three, IslandSamples.media()), display, IslandSettings()).trailing.width / display.density
        assertEquals("the bars, a gap, then three faces", alone + IslandSizing.FACES_GAP_DP + IslandSizing.unreadFacesDp(3), beside, 1f)
    }

    @Test
    fun theStacksOwnPillIsItsFaces() {
        val own = IslandLayouts.target(IslandSamples.withUnread(three), display, IslandSettings())
        assertEquals(IslandSizing.unreadFacesDp(3), own.trailing.width / display.density, 1f)
    }

    @Test
    fun theCardListsThreeConversationsAndCountsThemAll() {
        val plan = IslandCards.plan(five, IslandPresentation.EXPANDED, bodyWidthDp = 280f)
        assertEquals("5 unread", plan.label)
        assertEquals(
            listOf(CardRowKind.UNREAD, CardRowKind.UNREAD, CardRowKind.UNREAD, CardRowKind.ACTIONS),
            plan.rows.map { it.kind },
        )
        assertEquals(listOf(0, 1, 2), plan.rows.filter { it.kind == CardRowKind.UNREAD }.map { it.item })
        assertTrue(plan.rows.filter { it.kind == CardRowKind.UNREAD }.all { it.heightDp >= IslandCards.UNREAD_ROW_DP })
    }

    @Test
    fun theCardFitsTheRoomTheWindowKeepsAtTheLargestTextWithItsNameInTheBody() {
        for (scale in listOf(0.85f, 1f, 1.15f, 2f)) {
            val plan = IslandCards.plan(five, IslandPresentation.EXPANDED, bodyWidthDp = 240f, fontScale = scale, headerWidthDp = 10f)
            assertTrue("the name leads the body", plan.labelInBody)
            assertTrue("scale=$scale body=${plan.bodyHeightDp}", plan.bodyHeightDp <= IslandCards.MAX_BODY_DP)
        }
    }

    @Test
    fun lockedTheCardKeepsItsRowsAndOnlyClear() {
        val locked = IslandSamples.unreadStack(private = true).forDisplay(locked = true)
        val plan = IslandCards.plan(locked, IslandPresentation.EXPANDED, bodyWidthDp = 280f)
        assertEquals(3, plan.rows.count { it.kind == CardRowKind.UNREAD })
        assertEquals(listOf("Clear"), locked.actions.map { it.label })
        assertTrue(locked.unread.all { it.content.title == "Chat" && it.content.subtitle == null })
    }
}
