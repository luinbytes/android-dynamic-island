package dev.luinbytes.dynamicisland.sources.notification

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Icon
import android.os.Handler
import java.util.concurrent.Executors

/**
 * Turns another app's [Icon] into a small bitmap away from the main thread. An icon can point at
 * a content URI or a resource in the other app, so loading it may block or fail.
 *
 * One load runs per id at a time. Asking again for the same id while one is running replaces the
 * request, so a notification that updates quickly never builds a backlog. Main thread only,
 * apart from the decoding itself.
 */
internal class LargeIconLoader(private val context: Context, private val mainHandler: Handler) {
    private class Request(var icon: Icon, var onLoaded: (Bitmap?) -> Unit, var superseded: Boolean = false)

    private val executor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "island-icons").apply { isDaemon = true }
    }
    private val requests = HashMap<String, Request>()

    /** [onLoaded] runs on the main thread with null when the icon could not be loaded. */
    fun load(id: String, icon: Icon, onLoaded: (Bitmap?) -> Unit) {
        val running = requests[id]
        if (running != null) {
            running.icon = icon
            running.onLoaded = onLoaded
            running.superseded = true
            return
        }
        Request(icon, onLoaded).also { requests[id] = it }.let { run(id, it) }
    }

    fun cancel(id: String) {
        requests.remove(id)
    }

    fun cancelAll() = requests.clear()

    private fun run(id: String, request: Request) {
        request.superseded = false
        val icon = request.icon
        executor.execute {
            val bitmap = decode(icon)
            mainHandler.post {
                if (requests[id] !== request) return@post
                if (request.superseded) {
                    run(id, request)
                } else {
                    requests.remove(id)
                    request.onLoaded(bitmap)
                }
            }
        }
    }

    // The project has no KTX dependency; the platform calls are the same thing.
    @SuppressLint("UseKtx")
    private fun decode(icon: Icon): Bitmap? = try {
        val drawable = icon.loadDrawable(context)
        val source = (drawable as? BitmapDrawable)?.bitmap
        when {
            drawable == null -> null
            source != null -> bounded(source)
            else -> {
                val width = drawable.intrinsicWidth.takeIf { it > 0 } ?: MAX_SIZE
                val height = drawable.intrinsicHeight.takeIf { it > 0 } ?: MAX_SIZE
                val scale = minOf(1f, MAX_SIZE.toFloat() / maxOf(width, height))
                val w = (width * scale).toInt().coerceAtLeast(1)
                val h = (height * scale).toInt().coerceAtLeast(1)
                Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { bitmap ->
                    drawable.setBounds(0, 0, w, h)
                    drawable.draw(Canvas(bitmap))
                }
            }
        }
    } catch (_: RuntimeException) {
        null
    } catch (_: OutOfMemoryError) {
        // A huge image from another app is that app's mistake; fall back to its small icon.
        null
    }

    @SuppressLint("UseKtx")
    private fun bounded(source: Bitmap): Bitmap? {
        if (source.isRecycled || source.width <= 0 || source.height <= 0) return null
        val scale = minOf(1f, MAX_SIZE.toFloat() / maxOf(source.width, source.height))
        if (scale < 1f) {
            val w = (source.width * scale).toInt().coerceAtLeast(1)
            val h = (source.height * scale).toInt().coerceAtLeast(1)
            return Bitmap.createScaledBitmap(source, w, h, true)
        }
        // Copy so the card never holds a hardware bitmap or one the other app may still own.
        return source.copy(Bitmap.Config.ARGB_8888, false)
    }

    private companion object {
        const val MAX_SIZE = 192
    }
}
