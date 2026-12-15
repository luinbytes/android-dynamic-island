package dev.luinbytes.dynamicisland.geometry

import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandAction
import dev.luinbytes.dynamicisland.core.IslandActionRole
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandDetails
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandLevel
import dev.luinbytes.dynamicisland.core.IslandPalette
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandProgress
import dev.luinbytes.dynamicisland.core.IslandTemplate
import dev.luinbytes.dynamicisland.core.forDisplay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where a level bar and the sound output button go in a card, and what a place on the bar means. */
class LevelPlanTest {
    private val off = IslandAction("off", "Turn off", IslandGlyph.FLASHLIGHT, IslandActionRole.PRIMARY)
    private val flashlight = IslandContent(
        template = IslandTemplate.STATUS,
        icon = IslandIcon.Glyph(IslandGlyph.FLASHLIGHT),
        accent = IslandPalette.WARNING,
        title = "Flashlight",
        actions = listOf(off),
        level = IslandLevel(27, 45),
    )
    private val media = IslandContent(
        template = IslandTemplate.MEDIA,
        icon = IslandIcon.Glyph(IslandGlyph.MUSIC),
        accent = IslandPalette.MEDIA,
        title = "Night Drive",
        subtitle = "The Lighthouse Keepers",
        appLabel = "Music",
        accessory = IslandAccessory.Waveform(animating = true),
        progress = IslandProgress.Playback(74_000L, 221_000L, 1f, 0L, seekable = true),
        actions = listOf(IslandAction("toggle", "Pause", IslandGlyph.PAUSE, IslandActionRole.PRIMARY)),
    )
    private val output = IslandAction("output", "Sound output", IslandGlyph.HEADPHONES)

    private fun plan(content: IslandContent, mode: IslandPresentation = IslandPresentation.EXPANDED, fontScale: Float = 1f) =
        IslandCards.plan(content, mode, bodyWidthDp = 320f, fontScale = fontScale)

    // region Flashlight

    @Test
    fun theOpenFlashlightCardIsOneRowWithTheBrightnessInTheCameraRow() {
        val plan = plan(flashlight)
        assertEquals(listOf(CardRowKind.LEVEL), plan.rows.map { it.kind })
        assertEquals(IslandCards.TOUCH_ROW_DP, plan.rows.single().heightDp, 0f)
        assertNull("the button rides in the row, not beside the camera", plan.chip)
        assertEquals(IslandAccessory.Label("60%"), plan.value)
        assertEquals("Flashlight", plan.label)
        assertNull(plan.title)
        // The row ends in touch slack, so the black under the button is less than the usual padding.
        assertTrue(plan.bottomPadDp < IslandSizing.CARD_BOTTOM_PAD_DP)
    }

    @Test
    fun closedAndAsAPopUpTheFlashlightIsTheWingItAlwaysWas() {
        for (mode in listOf(IslandPresentation.COMPACT, IslandPresentation.ALERT, IslandPresentation.MULTIPLE)) {
            val plan = plan(flashlight, mode)
            assertTrue("$mode", plan.isWing)
            assertEquals("$mode", off, plan.chip)
            assertEquals("$mode: no number that only moves when it is dragged", IslandAccessory.None, plan.value)
        }
    }

    @Test
    fun aFlashlightWithOneBrightnessIsUnchanged() {
        val plain = flashlight.copy(level = null, subtitle = "On", accessory = IslandAccessory.Glyph(IslandGlyph.FLASHLIGHT))
        val plan = plan(plain)
        assertTrue(plan.isWing)
        assertEquals(off, plan.chip)
        assertEquals(IslandAccessory.Label("On"), plan.value)
    }

    @Test
    fun onALockedPhoneTheFlashlightKeepsItsButtonAndLosesTheBar() {
        val plan = plan(flashlight.forDisplay(locked = true))
        assertTrue(plan.isWing)
        assertEquals(off, plan.chip)
    }

    // endregion

    // region Music

    @Test
    fun theVolumeOfWhatIsCastToSitsBetweenTheSeekBarAndTheButtons() {
        val without = plan(media)
        val with = plan(media.copy(level = IslandLevel(12, 20)))
        assertEquals(listOf(CardRowKind.MEDIA, CardRowKind.SEEK, CardRowKind.TRANSPORT), without.rows.map { it.kind })
        assertEquals(listOf(CardRowKind.MEDIA, CardRowKind.SEEK, CardRowKind.LEVEL, CardRowKind.TRANSPORT), with.rows.map { it.kind })
        val row = with.rows[2]
        assertEquals("as tall as the seek bar", IslandCards.SEEK_ROW_DP, row.heightDp, 0f)
        assertEquals("the buttons stay where they were under a bar", without.rows[2], with.rows[3])
        // The two bars are as far apart to the eye as any two rows: their touch slack overlaps the gap.
        val slack = (IslandCards.SEEK_ROW_DP - IslandCards.SEEK_VISIBLE_DP) / 2f
        assertEquals(maxOf(0f, IslandSizing.ROW_GAP_DP - 2f * slack), row.gapBeforeDp, 0.001f)
        assertEquals(row.heightDp + row.gapBeforeDp, with.bodyHeightDp - without.bodyHeightDp, 0.001f)
        assertEquals(without.bottomPadDp, with.bottomPadDp, 0f)
    }

    @Test
    fun theVolumeAlsoFollowsAPlainBarAndStandsAloneWithoutOne() {
        val unknown = media.copy(progress = IslandProgress.Indeterminate, level = IslandLevel(1, 2))
        assertEquals(listOf(CardRowKind.MEDIA, CardRowKind.PROGRESS, CardRowKind.LEVEL, CardRowKind.TRANSPORT), plan(unknown).rows.map { it.kind })
        val none = media.copy(progress = null, level = IslandLevel(1, 2))
        assertEquals(listOf(CardRowKind.MEDIA, CardRowKind.LEVEL, CardRowKind.TRANSPORT), plan(none).rows.map { it.kind })
    }

    @Test
    fun theOutputButtonAddsNoRowAndOnlyMakesAShortTitleRowTallEnoughToPress() {
        val without = plan(media)
        val with = plan(media.copy(output = output))
        assertEquals(without.rows.map { it.kind }, with.rows.map { it.kind })
        assertTrue(with.rows[0].heightDp >= IslandCards.OUTPUT_ROW_DP)
        assertEquals(without.rows.drop(1), with.rows.drop(1))

        val oneLine = media.copy(subtitle = null)
        assertTrue(plan(oneLine).rows[0].heightDp < IslandCards.OUTPUT_ROW_DP)
        assertEquals(IslandCards.OUTPUT_ROW_DP, plan(oneLine.copy(output = output)).rows[0].heightDp, 0f)

        // Beside a cover the row is already taller than the button needs.
        val large = plan(media.copy(output = output), fontScale = 1.5f)
        assertEquals(plan(media, fontScale = 1.5f).rows, large.rows)
    }

    @Test
    fun theNameOfTheOutputRidesInTheCameraRowAndChangesNoRow() {
        val named = media.copy(details = IslandDetails(headerText = "Pixel Buds Pro"), output = output)
        val plan = plan(named)
        assertEquals("Pixel Buds Pro", plan.note)
        assertEquals(plan(media.copy(output = output)).rows, plan.rows)
        assertEquals("the bars stay beside the camera", media.accessory, plan.value)
        assertNull("a name that only repeats the app is dropped", plan(media.copy(details = IslandDetails(headerText = "music"))).note)
    }

    @Test
    fun theCastDrawingIsNotShownTwice() {
        val cast = IslandAccessory.Glyph(IslandGlyph.CAST)
        val casting = media.copy(accessory = cast, details = IslandDetails(headerText = "Casting"))
        assertEquals("without the button the camera row shows it", cast, plan(casting).value)
        val withButton = plan(casting.copy(output = output.copy(glyph = IslandGlyph.CAST)))
        assertEquals(IslandAccessory.None, withButton.value)
        assertEquals("Casting", withButton.note)
    }

    // endregion

    // region What a place on the bar means

    @Test
    fun aPlaceOnTheBarIsAWholeLevel() {
        assertEquals(0, IslandCards.levelAt(0f, 0, 20))
        assertEquals(10, IslandCards.levelAt(0.5f, 0, 20))
        assertEquals(20, IslandCards.levelAt(1f, 0, 20))
        assertEquals(12, IslandCards.levelAt(0.61f, 0, 20))
        assertEquals("past the ends is the end", 20, IslandCards.levelAt(3f, 0, 20))
        assertEquals(0, IslandCards.levelAt(-1f, 0, 20))
        assertEquals(0, IslandCards.levelAt(Float.NaN, 0, 20))
    }

    @Test
    fun theFlashlightCannotBeDraggedToNothing() {
        assertEquals(1, IslandCards.levelAt(0f, 1, 45))
        assertEquals(1, IslandCards.levelAt(0.01f, 1, 45))
        assertEquals(27, IslandCards.levelAt(0.6f, 1, 45))
        assertEquals(45, IslandCards.levelAt(1f, 1, 45))
        assertEquals("on or off only", 1, IslandCards.levelAt(0.3f, 1, 1))
        var last = 0
        for (step in 0..200) {
            val level = IslandCards.levelAt(step / 200f, 1, 5)
            assertTrue("never down as the finger goes right", level >= last && level in 1..5)
            last = level
        }
        assertEquals(5, last)
    }

    @Test
    fun aLevelIsSaidAsAPercentageAndNeverAsNothingWhileItIsOn() {
        assertEquals("60%", IslandCards.levelPercentLabel(IslandLevel(27, 45)))
        assertEquals("100%", IslandCards.levelPercentLabel(IslandLevel(45, 45)))
        assertEquals("1%", IslandCards.levelPercentLabel(IslandLevel(1, 500)))
        assertEquals("a volume can be nothing", "0%", IslandCards.levelPercentLabel(IslandLevel(0, 20)))
        assertEquals("0%", IslandCards.levelPercentLabel(IslandLevel(0, 0)))
    }

    // endregion
}
