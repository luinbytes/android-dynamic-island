package dev.luinbytes.dynamicisland.sources

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Size
import dev.luinbytes.dynamicisland.core.DiagnosticLine
import dev.luinbytes.dynamicisland.core.IslandAdapter
import dev.luinbytes.dynamicisland.core.IslandLog
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSettingsStore
import dev.luinbytes.dynamicisland.core.IslandStateEngine
import dev.luinbytes.dynamicisland.sources.screenshot.DeleteScreenshotActivity
import dev.luinbytes.dynamicisland.sources.screenshot.Screenshot
import dev.luinbytes.dynamicisland.sources.screenshot.ScreenshotShelf
import dev.luinbytes.dynamicisland.sources.screenshot.ScreenshotWatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * The screenshot shelf. While it is switched on and Island may see the phone's photos, it
 * listens for the photo library to change and looks for a screenshot saved in the last few
 * seconds. The pop up comes once the file is complete, so it is never in the screenshot it
 * shows. Share, Edit and Delete hand the picture to other apps, or to Android's own prompt.
 *
 * Nothing is read until the switch is on and the permission granted, and nothing is kept: no
 * name, folder or picture is stored or logged. Off, Island stops listening at once.
 */
object ScreenshotSource : IslandAdapter {
    override val idPrefix = "screenshot"

    /** A press hands the picture to another screen at once; there is nothing to wait for. */
    override val actionsSettleInstantly = true

    /** Android 10 is where the photo library says which folder a picture is in and makes thumbnails. */
    val supported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    /** Android 11 is where Android has a prompt to delete another app's picture. */
    private val canDelete get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

    /** What Android calls seeing the phone's photos: its own permission from Android 13 on. */
    val permission: String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE

    /** The thumbnail is asked for at this size, in pixels; the open card draws it about this tall. */
    private const val THUMBNAIL_PX = 360

    private val handler = Handler(Looper.getMainLooper())
    private var appContext: Context? = null

    /** Set while Island listens. A result from a watch that has since ended is dropped. */
    private var watch: ScreenshotWatch? = null
    private var observer: ContentObserver? = null

    /**
     * The screenshot of the latest shelf. Its buttons and a tap act on this one only, and only
     * while its pop up is showing: the runtime refuses a button on a pop up that has gone. Kept
     * past the pop up for the tap, which takes the pop up away before it opens the picture.
     */
    private var shown: Screenshot? = null

    /** Stands in for the wall clock in unit tests. */
    @Volatile
    internal var clockForTest: (() -> Long)? = null

    /** Stands in for the thread that reads the photo library, in unit tests. */
    @Volatile
    internal var ioForTest: Executor? = null

    /** Stands in for the photo library's thumbnails in unit tests, which have no decoder. */
    @Volatile
    internal var thumbnailForTest: ((Uri) -> Bitmap?)? = null

    private val io: Executor by lazy {
        Executors.newSingleThreadExecutor { task -> Thread(task, "island-screenshots").apply { isDaemon = true } }
    }

    private fun nowSeconds(): Long = (clockForTest?.invoke() ?: System.currentTimeMillis()) / 1_000L

    private fun background(task: () -> Unit) = (ioForTest ?: io).execute(task)

    fun permitted(context: Context): Boolean = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun uri(id: Long): Uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)

    override fun start(context: Context) {
        if (appContext != null) return
        appContext = context.applicationContext
        sync("start")
    }

    override fun onSettingsChanged(previous: IslandSettings, current: IslandSettings) {
        if (previous.screenshotShelf != current.screenshotShelf) sync("setting")
    }

    /** The user may have allowed or taken back the photos permission while the app was out of sight. */
    override fun onForeground() = sync("foreground")

    private fun wanted(context: Context): Boolean =
        supported && IslandSettingsStore.settings.screenshotShelf && permitted(context)

    /** Listens exactly while it is wanted. Calling it again changes nothing. */
    private fun sync(why: String) {
        val context = appContext ?: return
        val wanted = wanted(context)
        if (wanted == (watch != null)) return
        IslandLog.log(
            "screenshot",
            "shelf listening=$wanted ($why) setting=${IslandSettingsStore.settings.screenshotShelf} " +
                "permitted=${permitted(context)} sdk=${Build.VERSION.SDK_INT}",
        )
        if (wanted) listen(context) else stopListening(context)
    }

    private fun listen(context: Context) {
        val started = ScreenshotWatch(nowSeconds())
        val listener = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) = look(started)
        }
        try {
            context.contentResolver.registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, listener)
        } catch (error: RuntimeException) {
            IslandLog.log("screenshot", "could not listen to the photo library: ${error.javaClass.simpleName}")
            return
        }
        watch = started
        observer = listener
    }

    private fun stopListening(context: Context) {
        observer?.let { listener -> runCatching { context.contentResolver.unregisterContentObserver(listener) } }
        observer = null
        watch = null
        shown = null
        if (IslandStateEngine.dismissAlert(ScreenshotShelf.ALERT_ID)) IslandLog.log("screenshot", "shelf withdrawn: listening stopped")
    }

    /** The photo library changed: something may have been saved. Reads it away from the main thread. */
    private fun look(from: ScreenshotWatch) {
        val context = appContext ?: return
        val since = nowSeconds() - ScreenshotWatch.FRESH_SECONDS
        background {
            val found = read(context, since)
            handler.post { onFound(from, found) }
        }
    }

    private fun onFound(from: ScreenshotWatch, found: List<Screenshot>?) {
        if (watch !== from) return
        if (found == null) {
            // Taken back in the Settings app while Island was listening.
            sync("the photo library refused")
            return
        }
        val shot = from.next(found, nowSeconds()) ?: return
        val context = appContext ?: return
        background {
            val thumbnail = thumbnail(context, shot)
            handler.post { show(from, shot, thumbnail) }
        }
    }

    private fun show(from: ScreenshotWatch, shot: Screenshot, thumbnail: Bitmap?) {
        if (watch !== from) return
        val posted = IslandStateEngine.postAlert(ScreenshotShelf.alert(shot, thumbnail, canDelete))
        if (posted) shown = shot
        IslandLog.log("screenshot", "new screenshot, shelf posted=$posted thumbnail=${thumbnail != null}")
    }

    /**
     * The screenshots saved since [sinceSeconds], newest first, or null when the photo library
     * refused to be read. Runs off the main thread.
     */
    private fun read(context: Context, sinceSeconds: Long): List<Screenshot>? {
        val columns = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.RELATIVE_PATH,
            MediaStore.Images.Media.MIME_TYPE,
            MediaStore.Images.Media.SIZE,
            MediaStore.Images.Media.DATE_ADDED,
        )
        return try {
            // Pictures still being written are left out by the photo library itself.
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                columns,
                "${MediaStore.Images.Media.DATE_ADDED} >= ?",
                arrayOf(sinceSeconds.toString()),
                "${MediaStore.Images.Media.DATE_ADDED} DESC",
            )?.use { cursor ->
                val out = ArrayList<Screenshot>(cursor.count)
                while (cursor.moveToNext()) {
                    Screenshot.of(
                        id = cursor.getLong(0),
                        relativePath = cursor.getString(1),
                        mimeType = cursor.getString(2),
                        sizeBytes = if (cursor.isNull(3)) 0L else cursor.getLong(3),
                        addedAtSeconds = cursor.getLong(4),
                    )?.let(out::add)
                }
                out
            }.orEmpty()
        } catch (_: SecurityException) {
            null
        } catch (error: RuntimeException) {
            IslandLog.log("screenshot", "photo library read failed: ${error.javaClass.simpleName}")
            emptyList()
        }
    }

    private fun thumbnail(context: Context, shot: Screenshot): Bitmap? {
        val uri = uri(shot.id)
        thumbnailForTest?.let { return it(uri) }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return try {
            context.contentResolver.loadThumbnail(uri, Size(THUMBNAIL_PX, THUMBNAIL_PX), null)
        } catch (error: Exception) {
            // Gone already, or not readable: the shelf shows without its picture.
            IslandLog.log("screenshot", "no thumbnail: ${error.javaClass.simpleName}")
            null
        }
    }

    override fun performAction(sourceId: String, actionId: String): Boolean {
        val shot = shown?.takeIf { ScreenshotShelf.sourceId(it.id) == sourceId } ?: return false
        val context = appContext ?: return false
        val uri = uri(shot.id)
        val started = when (actionId) {
            ScreenshotShelf.ACTION_SHARE -> share(context, uri, shot.mimeType)
            ScreenshotShelf.ACTION_EDIT -> edit(context, uri, shot.mimeType)
            ScreenshotShelf.ACTION_DELETE -> canDelete && delete(context, uri)
            else -> return false
        }
        IslandLog.log("screenshot", "$actionId started=$started")
        // Another screen has the picture now; the shelf has done its job.
        if (started) IslandStateEngine.dismissAlert(ScreenshotShelf.ALERT_ID)
        return started
    }

    /** A tap on the shelf shows the screenshot in the phone's own viewer. */
    override fun open(sourceId: String): Boolean {
        val shot = shown?.takeIf { ScreenshotShelf.sourceId(it.id) == sourceId } ?: return false
        val context = appContext ?: return false
        val opened = start(context, viewing(uri(shot.id), shot.mimeType))
        IslandLog.log("screenshot", "open started=$opened")
        return opened
    }

    private fun viewing(uri: Uri, mimeType: String): Intent =
        Intent(Intent.ACTION_VIEW).setDataAndType(uri, mimeType).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

    /** Android's share sheet, with the picture given to whichever app is picked. */
    private fun share(context: Context, uri: Uri, mimeType: String): Boolean {
        val send = Intent(Intent.ACTION_SEND)
            .setType(mimeType)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // Also as the clip, which carries the grant through the share sheet and gives it a preview.
        send.clipData = ClipData.newRawUri(ScreenshotShelf.TITLE, uri)
        return start(context, Intent.createChooser(send, null))
    }

    /** The phone's editor for pictures, or its viewer where no app says it edits. */
    private fun edit(context: Context, uri: Uri, mimeType: String): Boolean {
        val editing = Intent(Intent.ACTION_EDIT).setDataAndType(uri, mimeType).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return start(context, editing, quiet = true) || start(context, viewing(uri, mimeType))
    }

    /** Android's own prompt to delete the picture, which deletes it when the user says yes. */
    private fun delete(context: Context, uri: Uri): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        val prompt = try {
            MediaStore.createDeleteRequest(context.contentResolver, listOf(uri))
        } catch (error: RuntimeException) {
            IslandLog.log("screenshot", "no delete prompt: ${error.javaClass.simpleName}")
            return false
        }
        return start(context, DeleteScreenshotActivity.intent(context, prompt))
    }

    /** Starts [intent] from the application context. [quiet] leaves a missing app out of the log, as a fallback follows. */
    private fun start(context: Context, intent: Intent, quiet: Boolean = false): Boolean = try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (error: ActivityNotFoundException) {
        if (!quiet) IslandLog.log("screenshot", "no app for ${intent.action}")
        false
    } catch (error: RuntimeException) {
        IslandLog.log("screenshot", "could not start ${intent.action}: ${error.javaClass.simpleName}")
        false
    }

    override fun diagnostics(): List<DiagnosticLine> {
        val context = appContext ?: return emptyList()
        val value = when {
            !supported -> "needs Android 10"
            !IslandSettingsStore.settings.screenshotShelf -> "off"
            !permitted(context) -> "on, photos not allowed"
            watch == null -> "on, not listening"
            else -> "listening"
        }
        return listOf(DiagnosticLine("Screenshot shelf", value))
    }

    /** Forgets everything between unit tests. */
    internal fun resetForTest() {
        appContext?.let(::stopListening)
        appContext = null
        shown = null
        clockForTest = null
        ioForTest = null
        thumbnailForTest = null
    }
}
