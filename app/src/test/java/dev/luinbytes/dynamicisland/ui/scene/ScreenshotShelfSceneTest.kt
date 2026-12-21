package dev.luinbytes.dynamicisland.ui.scene

import android.app.Application
import dev.luinbytes.dynamicisland.core.IslandAlert
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSnapshot
import dev.luinbytes.dynamicisland.geometry.CardRowKind
import dev.luinbytes.dynamicisland.geometry.DevicePresets
import dev.luinbytes.dynamicisland.geometry.IslandLayouts
import dev.luinbytes.dynamicisland.sources.screenshot.Screenshot
import dev.luinbytes.dynamicisland.sources.screenshot.ScreenshotShelf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What the screenshot shelf looks like: the picture and "Saved" beside the camera, and opened, the picture with its buttons. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class)
class ScreenshotShelfSceneTest {
    private val picture = Cases.screenshot()
    private val shot = Screenshot(id = 42L, mimeType = "image/png", sizeBytes = 1_234_567L, addedAtSeconds = 0L)

    private fun shelf(canDelete: Boolean = true, thumbnail: android.graphics.Bitmap? = picture): IslandAlert =
        ScreenshotShelf.alert(shot, thumbnail, canDelete)

    private fun glance(alert: IslandAlert = shelf()): IslandSnapshot = Cases.snapshot(IslandPresentation.ALERT, emptyList(), alert = alert)

    @Test
    fun theGlanceIsThePictureAndSavedBesideTheCameraWithNothingToPress() {
        for (display in DevicePresets.all) {
            val layout = IslandLayouts.target(glance(), display, IslandSettings())
            if (!layout.visible) continue
            val stage = resolveStage(glance(), layout, locked = false)!!
            val where = display.name
            assertTrue(where, stage.isWing)
            assertSame(where, picture, (stage.plan?.icon as? IslandIcon.Image)?.bitmap)
            assertEquals(where, "", stage.plan?.label)
            assertTrue(where, stage.content.actions.isEmpty())
            // The picture says what it is to the eye only; the ear hears the name.
            assertEquals(where, "Screenshot, Saved", stageLabel(stage))
        }
    }

    @Test
    fun pulledOpenThePictureLeadsItsTitleWithShareEditAndDeleteUnderIt() {
        val display = DevicePresets.pixel9ProXl
        val opened = glance().pulledOpen(locked = false)
        assertNotNull("a pull opens the shelf in place", opened)
        val layout = IslandLayouts.target(opened!!, display, IslandSettings())
        val stage = resolveStage(opened, layout, locked = false)!!
        val plan = stage.plan!!
        assertEquals(listOf(CardRowKind.MEDIA, CardRowKind.ACTIONS), plan.rows.map { it.kind })
        assertEquals("Screenshot", plan.title)
        assertEquals("1.2 MB", plan.text)
        // The camera row says when, as every pop up does, and leaves the name to the picture.
        assertEquals("", plan.label)
        assertTrue(plan.ago)
        assertEquals(listOf("Share", "Edit", "Delete"), stage.content.actions.map { it.label })
    }

    @Test
    fun withoutAPromptToDeleteThereIsNoDeleteButton() {
        val opened = glance(shelf(canDelete = false)).copy(alertOpened = true)
        val stage = resolveStage(opened, IslandLayouts.target(opened, DevicePresets.pixel9ProXl, IslandSettings()), locked = false)!!
        assertEquals(listOf("Share", "Edit"), stage.content.actions.map { it.label })
    }

    @Test
    fun onALockedPhoneThePictureStaysHiddenAndThePopUpCannotBeOpened() {
        val snapshot = glance()
        val stage = resolveStage(snapshot, IslandLayouts.target(snapshot, DevicePresets.pixel9ProXl, IslandSettings()), locked = true)!!
        assertNull(stage.content.artwork)
        assertEquals(IslandIcon.Glyph(IslandGlyph.SCREENSHOT), stage.plan?.icon)
        assertEquals("Screenshot", stage.plan?.label)
        assertEquals("Screenshot, 1 new", stageLabel(stage))
        assertNull("a pull leads nowhere while the phone is locked", snapshot.pulledOpen(locked = true))
    }

    @Test
    fun withoutAThumbnailTheShelfStillSaysAScreenshotWasSaved() {
        val snapshot = glance(shelf(thumbnail = null))
        val stage = resolveStage(snapshot, IslandLayouts.target(snapshot, DevicePresets.pixel9ProXl, IslandSettings()), locked = false)!!
        assertTrue(stage.isWing)
        assertEquals(IslandIcon.Glyph(IslandGlyph.SCREENSHOT), stage.plan?.icon)
        assertEquals("Screenshot, Saved", stageLabel(stage))
    }
}
