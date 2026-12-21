package dev.luinbytes.dynamicisland.sources

import android.Manifest
import android.app.Application
import android.app.PendingIntent
import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.provider.MediaStore
import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.IslandRuntime
import dev.luinbytes.dynamicisland.core.IslandAlert
import dev.luinbytes.dynamicisland.core.IslandInteractor
import dev.luinbytes.dynamicisland.core.IslandLog
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSettingsStore
import dev.luinbytes.dynamicisland.core.IslandStateEngine
import dev.luinbytes.dynamicisland.sources.screenshot.DeleteScreenshotActivity
import dev.luinbytes.dynamicisland.sources.screenshot.ScreenshotShelf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.Executor

/** The screenshot shelf end to end, against a photo library that holds what each test saves in it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ScreenshotSourceTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val engine = IslandStateEngine
    private var now = 1_800_000_000_000L
    private val thumbnail: Bitmap = Bitmap.createBitmap(90, 200, Bitmap.Config.ARGB_8888)

    /** A photo library with the rows of [FakeMedia.rows]. It counts what it is asked, and answers the delete prompt request. */
    class FakeMedia : ContentProvider() {
        override fun onCreate() = true

        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor {
            queries++
            if (refuse) throw SecurityException("photos not allowed")
            val columns = projection ?: emptyArray()
            val cursor = MatrixCursor(columns)
            rows.forEach { row -> cursor.addRow(columns.map { row[it] }) }
            return cursor
        }

        override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
            deleteAsked = method
            val prompt = PendingIntent.getActivity(context, 0, Intent("test.DELETE_PROMPT"), PendingIntent.FLAG_IMMUTABLE)
            return Bundle().apply { putParcelable("result", prompt) }
        }

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0

        companion object {
            val rows = mutableListOf<Map<String, Any?>>()
            var queries = 0
            var refuse = false
            var deleteAsked: String? = null
        }
    }

    private fun image(id: Long, folder: String = "Pictures/Screenshots/", addedMs: Long = now, bytes: Long = 1_234_567L) = mapOf<String, Any?>(
        MediaStore.Images.Media._ID to id,
        MediaStore.Images.Media.RELATIVE_PATH to folder,
        MediaStore.Images.Media.MIME_TYPE to "image/png",
        MediaStore.Images.Media.SIZE to bytes,
        MediaStore.Images.Media.DATE_ADDED to addedMs / 1_000L,
        MediaStore.Images.Media.DISPLAY_NAME to "Screenshot_20261221-101500_Chat.png",
    )

    private fun uri(id: Long): Uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)

    /** Saves [row] in the library and says so, the way the phone's screenshot tool does. */
    private fun save(row: Map<String, Any?>) {
        FakeMedia.rows += row
        changed(row[MediaStore.Images.Media._ID] as Long)
    }

    private fun changed(id: Long) {
        app.contentResolver.notifyChange(uri(id), null)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun shelf(): IslandAlert? = engine.alerts.singleOrNull { it.id == ScreenshotShelf.ALERT_ID }

    private fun allow() = shadowOf(app).grantPermissions(Manifest.permission.READ_MEDIA_IMAGES)

    private fun on(settings: IslandSettings = IslandSettings(screenshotShelf = true)) {
        IslandSettingsStore.setForTest(settings)
        ScreenshotSource.onSettingsChanged(IslandSettings(), IslandSettingsStore.settings)
    }

    @Before
    fun setUp() {
        engine.threadGuard = {}
        engine.reset()
        IslandLog.clear()
        FakeMedia.rows.clear()
        FakeMedia.queries = 0
        FakeMedia.refuse = false
        FakeMedia.deleteAsked = null
        Robolectric.setupContentProvider(FakeMedia::class.java, MediaStore.AUTHORITY)
        ScreenshotSource.resetForTest()
        ScreenshotSource.clockForTest = { now }
        ScreenshotSource.ioForTest = Executor { it.run() }
        ScreenshotSource.thumbnailForTest = { thumbnail }
        IslandRuntime.lockedForTest = false
        IslandRuntime.adaptersForTest = listOf(ScreenshotSource)
        IslandSettingsStore.setForTest(IslandSettings())
    }

    @After
    fun tearDown() {
        IslandRuntime.lockedForTest = null
        IslandRuntime.adaptersForTest = null
        ScreenshotSource.resetForTest()
        engine.reset()
        IslandSettingsStore.setForTest(IslandSettings())
    }

    @Test
    fun withoutTheSwitchOrThePermissionThePhotoLibraryIsNeverRead() {
        allow()
        ScreenshotSource.start(app)
        save(image(1))

        shadowOf(app).denyPermissions(Manifest.permission.READ_MEDIA_IMAGES)
        on()
        save(image(2))
        ScreenshotSource.onForeground()
        save(image(3))

        assertNull(shelf())
        assertEquals(0, FakeMedia.queries)
    }

    @Test
    fun aNewScreenshotShowsItsPictureAndSavedAndNothingAboutItIsLogged() {
        allow()
        on()
        ScreenshotSource.start(app)
        now += 2_000L
        save(image(42, addedMs = now - 500L))

        val alert = shelf()!!
        assertEquals("screenshot:42", alert.sourceId)
        assertSame(thumbnail, alert.content.artwork)
        assertEquals(IslandAccessory.Label("Saved"), alert.content.accessory)
        assertTrue("a locked phone does not show the picture", alert.content.sensitive)

        val opened = alert.detail!!
        assertSame(thumbnail, opened.artwork)
        assertEquals("Screenshot", opened.title)
        assertEquals("1.2 MB", opened.subtitle)
        assertEquals(listOf("Share", "Edit", "Delete"), opened.actions.map { it.label })
        assertTrue(opened.actions.all { it.needsUnlock })

        val log = IslandLog.lines().joinToString("\n")
        for (secret in listOf("Screenshot_2026", "Chat.png", "Pictures/Screenshots", "content://media")) {
            assertFalse("the log holds \"$secret\"", log.contains(secret))
        }
    }

    @Test
    fun onlyScreenshotsSavedSinceTheShelfWasSwitchedOnAndInTheLastFewSecondsCount() {
        FakeMedia.rows += image(1, addedMs = now - 1_000L)
        allow()
        on()
        ScreenshotSource.start(app)
        // Taken a moment before the switch went on.
        changed(1)
        assertNull(shelf())

        now += 5_000L
        save(image(2, folder = "DCIM/Camera/"))
        save(image(3, folder = "Download/"))
        assertNull("a camera photo or a download is not a screenshot", shelf())

        now += 30_000L
        save(image(4, addedMs = now - 20_000L))
        assertNull("noticed too late to be just taken", shelf())

        save(image(5, folder = "DCIM/Screenshots"))
        assertEquals("screenshot:5", shelf()?.sourceId)
    }

    @Test
    fun theLibraryChangingAgainBringsNoSecondShelfForTheSameScreenshot() {
        allow()
        on()
        ScreenshotSource.start(app)
        now += 1_000L
        save(image(7))
        assertNotNull(shelf())
        engine.dismissAlert(ScreenshotShelf.ALERT_ID)

        // The library says it changed once more for the same file, as it does when it finishes writing.
        changed(7)
        changed(7)
        assertNull(shelf())

        // A second screenshot takes the place of the first one's pop up.
        save(image(8))
        save(image(9))
        assertEquals("screenshot:9", shelf()?.sourceId)
        assertEquals(1, engine.alerts.count { it.id == ScreenshotShelf.ALERT_ID })
    }

    @Test
    fun shareEditAndDeleteHandThePictureOnAndTheShelfGoes() {
        allow()
        on()
        ScreenshotSource.start(app)
        now += 1_000L
        save(image(42))
        val id = shelf()!!.sourceId!!

        assertTrue(ScreenshotSource.performAction(id, ScreenshotShelf.ACTION_SHARE))
        val chooser = shadowOf(app).nextStartedActivity
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val send = chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals(Intent.ACTION_SEND, send.action)
        assertEquals("image/png", send.type)
        assertEquals(uri(42), send.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
        assertTrue(send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertNull("the shelf goes once the picture is handed on", shelf())

        save(image(43))
        assertTrue(ScreenshotSource.performAction("screenshot:43", ScreenshotShelf.ACTION_EDIT))
        val edit = shadowOf(app).nextStartedActivity
        assertEquals(Intent.ACTION_EDIT, edit.action)
        assertEquals(uri(43), edit.data)
        assertTrue(edit.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertEquals("only read access is passed on", 0, edit.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION)

        save(image(44))
        assertTrue(ScreenshotSource.performAction("screenshot:44", ScreenshotShelf.ACTION_DELETE))
        assertEquals("create_delete_request", FakeMedia.deleteAsked)
        val prompt = shadowOf(app).nextStartedActivity
        assertEquals(DeleteScreenshotActivity::class.java.name, prompt.component?.className)
        assertNotNull(DeleteScreenshotActivity.prompt(prompt))
        assertNull(shelf())
    }

    @Test
    fun theButtonsOfAScreenshotWhosePopUpWasReplacedDoNothing() {
        allow()
        on()
        ScreenshotSource.start(app)
        now += 1_000L
        save(image(1))
        save(image(2))

        assertFalse(ScreenshotSource.performAction("screenshot:1", ScreenshotShelf.ACTION_DELETE))
        assertNull(FakeMedia.deleteAsked)
        assertNull(shadowOf(app).nextStartedActivity)
        assertEquals("screenshot:2", shelf()?.sourceId)
    }

    @Test
    fun aTapOnTheShelfShowsTheScreenshotInTheViewerAndTheShelfGoes() {
        allow()
        on(IslandSettings(screenshotShelf = true, haptics = false))
        ScreenshotSource.start(app)
        now += 1_000L
        save(image(42))

        IslandInteractor.tap()
        val view = shadowOf(app).nextStartedActivity
        assertNotNull("the tap opened something", view)
        assertEquals(Intent.ACTION_VIEW, view.action)
        assertEquals(uri(42), view.data)
        assertTrue(view.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertNull(shelf())
        assertFalse(ScreenshotSource.open("screenshot:41"))
    }

    @Test
    fun aButtonPressedOnTheOpenedShelfReachesTheScreenshotButNotOnceTheShelfHasGone() {
        allow()
        on(IslandSettings(screenshotShelf = true, haptics = false))
        ScreenshotSource.start(app)
        now += 1_000L
        save(image(42))
        assertTrue(engine.openAlert(ScreenshotShelf.ALERT_ID))

        assertTrue(IslandInteractor.action("screenshot:42", ScreenshotShelf.ACTION_EDIT))
        assertEquals(Intent.ACTION_EDIT, shadowOf(app).nextStartedActivity.action)
        assertNull(shelf())

        assertFalse(IslandInteractor.action("screenshot:42", ScreenshotShelf.ACTION_DELETE))
        assertNull(FakeMedia.deleteAsked)
    }

    @Test
    fun switchingOffTakesTheShelfAwayAndStopsListening() {
        allow()
        on()
        ScreenshotSource.start(app)
        now += 1_000L
        save(image(1))
        assertNotNull(shelf())

        val before = IslandSettingsStore.settings
        IslandSettingsStore.setForTest(IslandSettings(screenshotShelf = false))
        ScreenshotSource.onSettingsChanged(before, IslandSettingsStore.settings)
        assertNull(shelf())

        val asked = FakeMedia.queries
        save(image(2))
        assertNull(shelf())
        assertEquals(asked, FakeMedia.queries)
    }

    @Test
    fun aPermissionTakenBackWhileListeningStopsTheListening() {
        allow()
        on()
        ScreenshotSource.start(app)
        now += 1_000L
        shadowOf(app).denyPermissions(Manifest.permission.READ_MEDIA_IMAGES)
        FakeMedia.refuse = true
        save(image(1))
        assertNull(shelf())

        val asked = FakeMedia.queries
        FakeMedia.refuse = false
        save(image(2))
        assertEquals("nothing is read once Android said no", asked, FakeMedia.queries)
        assertEquals("on, photos not allowed", ScreenshotSource.diagnostics().single().value)
    }
}
