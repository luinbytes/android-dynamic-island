package dev.luinbytes.dynamicisland.sources.notification

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import java.lang.reflect.Method
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Turns another app's [Icon] into a small bitmap away from the main thread. An icon can point at
 * a content URI or a resource in the other app, so loading it may block or fail.
 *
 * One load runs per id at a time. Asking again for the same id while one is running replaces the
 * request, so a notification that updates quickly never builds a backlog. Main thread only,
 * apart from the decoding itself.
 *
 * An icon that points at a content URI is read from the other app's process, which can take
 * seconds or never answer. Those are loaded on their own few threads and given up on after a
 * deadline, so one stuck app cannot hold up anybody else's picture.
 */
internal class LargeIconLoader(private val context: Context, private val mainHandler: Handler) {
    private class Request(var icon: Icon, var onLoaded: (Bitmap?) -> Unit, var superseded: Boolean = false)

    private val executor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "island-icons").apply { isDaemon = true }
    }

    /** For icons that are read from another app. No queue: when every thread is stuck, the load fails at once. */
    private val remoteExecutor = ThreadPoolExecutor(
        0,
        MAX_REMOTE_LOADS,
        REMOTE_IDLE_SECONDS,
        TimeUnit.SECONDS,
        SynchronousQueue(),
    ) { task -> Thread(task, "island-remote-icons").apply { isDaemon = true } }
    private val requests = HashMap<String, Request>()

    /** [onLoaded] runs on the main thread with null when the icon could not be loaded. */
    fun load(id: String, icon: Icon, onLoaded: (Bitmap?) -> Unit) {
        val running = requests[id]
        if (running != null) {
            // The same picture asked for again, as a notification that updates every second
            // does: the load that is running is the answer. Starting over each time would mean
            // a picture slower than the updates never arrives.
            if (!sameIcon(running.icon, icon)) {
                running.icon = icon
                running.superseded = true
            }
            running.onLoaded = onLoaded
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
        // Main thread only. Whichever of the decode and the deadline comes first ends this run.
        var finished = false
        val finish = { bitmap: Bitmap? ->
            if (!finished) {
                finished = true
                if (requests[id] === request) {
                    if (request.superseded) {
                        run(id, request)
                    } else {
                        requests.remove(id)
                        request.onLoaded(bitmap)
                    }
                }
            }
        }
        if (!readsFromAnotherApp(icon)) {
            executor.execute {
                val bitmap = decode(icon)
                mainHandler.post { finish(bitmap) }
            }
            return
        }
        val deadline = Runnable { finish(null) }
        try {
            remoteExecutor.execute {
                val bitmap = decode(icon)
                mainHandler.post {
                    mainHandler.removeCallbacks(deadline)
                    finish(bitmap)
                }
            }
        } catch (_: RejectedExecutionException) {
            mainHandler.post { finish(null) }
            return
        }
        mainHandler.postDelayed(deadline, REMOTE_TIMEOUT_MS)
    }

    /**
     * True when both point at the same picture: the same object, the same link, or the same
     * resource of the same app. Pictures carried as pixels are never compared; they decode at
     * once, so starting over costs nothing.
     */
    internal fun sameIcon(a: Icon, b: Icon): Boolean {
        if (a === b) return true
        return try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
                // Only a link is slow enough to matter, and its type and address are there but not public.
                return typeOf(a) == Icon.TYPE_URI && typeOf(b) == Icon.TYPE_URI &&
                    legacyUri?.let { uri -> uri.invoke(a) == uri.invoke(b) } == true
            }
            when {
                a.type != b.type -> false
                a.type == Icon.TYPE_URI || a.type == TYPE_URI_ADAPTIVE_BITMAP -> a.uri == b.uri
                a.type == Icon.TYPE_RESOURCE -> a.resId == b.resId && a.resPackage == b.resPackage
                else -> false
            }
        } catch (_: ReflectiveOperationException) {
            false
        } catch (_: RuntimeException) {
            false
        }
    }

    /** An icon whose type cannot be read is treated as remote, the safe assumption. */
    private fun readsFromAnotherApp(icon: Icon): Boolean {
        val type = typeOf(icon) ?: return true
        return type == Icon.TYPE_URI || type == TYPE_URI_ADAPTIVE_BITMAP
    }

    /**
     * Before Android 9 the type is there but not public. Asking for it by name is allowed on
     * those versions, and it keeps a plain bitmap from waiting behind other apps' pictures.
     */
    private fun typeOf(icon: Icon): Int? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) return icon.type
        return try {
            legacyType?.invoke(icon) as? Int
        } catch (_: ReflectiveOperationException) {
            null
        } catch (_: RuntimeException) {
            null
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
        const val MAX_REMOTE_LOADS = 3
        const val REMOTE_IDLE_SECONDS = 30L
        const val REMOTE_TIMEOUT_MS = 3_000L

        /** Icon.TYPE_URI_ADAPTIVE_BITMAP, which only has a name from API 30. */
        const val TYPE_URI_ADAPTIVE_BITMAP = 6

        /** Icon.getType and Icon.getUri as Android 8 has them: present, hidden, and not yet off limits. */
        val legacyType: Method? by lazy { legacyGetter("getType") }
        val legacyUri: Method? by lazy { legacyGetter("getUri") }

        private fun legacyGetter(name: String): Method? = try {
            Icon::class.java.getMethod(name)
        } catch (_: ReflectiveOperationException) {
            null
        } catch (_: RuntimeException) {
            null
        }
    }
}
