package dev.luinbytes.dynamicisland.sources.media

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.io.IOException
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.math.max

/** Bitmap handling for album art: bounded size, cheap change detection and accent sampling. */
internal object MediaArtwork {
    /** Longest side of anything handed to the renderer. */
    const val MAX_SIDE = 256

    private const val FINGERPRINT_GRID = 8
    private const val ACCENT_GRID = 24

    /**
     * A cheap content hash. Every metadata read unparcels a brand new Bitmap, so identity cannot
     * tell whether the cover actually changed. Returns null when the pixels cannot be read.
     */
    fun fingerprint(bitmap: Bitmap): Long? = try {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) {
            null
        } else if (isHardware(bitmap)) {
            // Hardware pixels cannot be sampled; the generation ID is stable for one instance.
            31L * bitmap.generationId + bitmap.width * 65_537L + bitmap.height
        } else {
            var hash = 1_125_899_906_842_597L
            hash = 31L * hash + bitmap.width
            hash = 31L * hash + bitmap.height
            for (pixel in sample(bitmap, FINGERPRINT_GRID)) hash = 31L * hash + pixel
            hash
        }
    } catch (_: RuntimeException) {
        null
    }

    /** Returns a bitmap no larger than [MAX_SIDE] that is safe to draw and sample, or null. */
    fun bounded(bitmap: Bitmap): Bitmap? = try {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) {
            null
        } else {
            val readable = if (isHardware(bitmap)) bitmap.copy(Bitmap.Config.ARGB_8888, false) else bitmap
            val longest = max(readable.width, readable.height)
            if (longest <= MAX_SIDE) {
                readable
            } else {
                val scale = MAX_SIDE.toFloat() / longest
                Bitmap.createScaledBitmap(
                    readable,
                    (readable.width * scale).toInt().coerceAtLeast(1),
                    (readable.height * scale).toInt().coerceAtLeast(1),
                    true,
                )
            }
        }
    } catch (_: RuntimeException) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }

    /** A vivid colour from the artwork, or null when it has none. */
    fun accent(bitmap: Bitmap): Int? = try {
        if (bitmap.isRecycled || isHardware(bitmap)) null else ArtworkAccent.pick(sample(bitmap, ACCENT_GRID))
    } catch (_: RuntimeException) {
        null
    }

    /** Reads a [grid] by [grid] lattice of pixels taken from the centre of each cell. */
    private fun sample(bitmap: Bitmap, grid: Int): IntArray {
        val columns = minOf(grid, bitmap.width)
        val rows = minOf(grid, bitmap.height)
        val pixels = IntArray(columns * rows)
        for (row in 0 until rows) {
            val y = ((row + 0.5f) * bitmap.height / rows).toInt().coerceAtMost(bitmap.height - 1)
            for (column in 0 until columns) {
                val x = ((column + 0.5f) * bitmap.width / columns).toInt().coerceAtMost(bitmap.width - 1)
                pixels[row * columns + column] = bitmap.getPixel(x, y)
            }
        }
        return pixels
    }

    private fun isHardware(bitmap: Bitmap): Boolean = bitmap.config == Bitmap.Config.HARDWARE
}

/**
 * Decodes artwork that a player publishes as a content:// link instead of a bitmap. Decoding runs
 * off the main thread; results are delivered on it. Web links are never fetched: the only
 * connection Island makes is the debug report upload the user asks for.
 *
 * The picture is read from the player's own process, which can take seconds or never answer.
 * Loads run on a few threads of their own and are given up on after a deadline, so one stuck
 * player cannot hold up the artwork of every other one.
 *
 * @param decoder reads one link; replaced in tests
 */
internal class MediaArtworkLoader(
    context: Context,
    decoder: ((uri: String) -> Bitmap?)? = null,
    private val onLoaded: (uri: String) -> Unit,
) {
    private val resolver: ContentResolver = context.applicationContext.contentResolver
    private val decoder: (String) -> Bitmap? = decoder ?: ::decode
    private val mainHandler = Handler(Looper.getMainLooper())

    /** No queue: when every thread is stuck in a player that does not answer, a load fails at once. */
    private val executor = ThreadPoolExecutor(
        0,
        MAX_LOADS,
        IDLE_SECONDS,
        TimeUnit.SECONDS,
        SynchronousQueue(),
    ) { task -> Thread(task, "island-artwork").apply { isDaemon = true } }

    /** Null value: the link was tried and gave nothing, so it is not tried again. */
    private val results = object : LinkedHashMap<String, Bitmap?>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap?>): Boolean {
            if (size <= MAX_ENTRIES) return false
            // With more players showing than there are places, a load pushes another player's
            // artwork out. That one must not be decoded again straight away, or the loads would
            // keep restarting one another for as long as the players stay.
            if (pushedOut.size >= MAX_PUSHED_OUT) pushedOut.clear()
            pushedOut[eldest.key] = SystemClock.elapsedRealtime()
            return true
        }
    }

    /** When a link last lost its place, by link. Links only, never pixels. */
    private val pushedOut = HashMap<String, Long>()
    private val pending = HashSet<String>()
    private var generation = 0

    /** Returns the decoded artwork if it is ready, and otherwise starts loading it. */
    fun get(uri: String?): Bitmap? {
        if (uri == null || !uri.startsWith(ContentResolver.SCHEME_CONTENT + "://", ignoreCase = true)) return null
        if (results.containsKey(uri)) return results[uri]
        val lostAt = pushedOut[uri]
        if (lostAt != null && SystemClock.elapsedRealtime() - lostAt < RELOAD_AFTER_MS) return null
        if (!pending.add(uri)) return null
        val requestedIn = generation
        // The player did not answer in time. The link may be tried again later, like one that
        // lost its place, and an answer that still comes is taken.
        val deadline = Runnable {
            if (requestedIn == generation && pending.remove(uri)) waitBeforeRetry(uri)
        }
        try {
            executor.execute {
                val bitmap = decoder(uri)
                mainHandler.post {
                    mainHandler.removeCallbacks(deadline)
                    // A result that arrives after access was lost must not bring artwork back.
                    if (requestedIn != generation) return@post
                    pending.remove(uri)
                    pushedOut.remove(uri)
                    results[uri] = bitmap
                    if (bitmap != null) onLoaded(uri)
                }
            }
        } catch (_: RejectedExecutionException) {
            // Every thread is waiting for a player that does not answer.
            pending.remove(uri)
            waitBeforeRetry(uri)
            return null
        }
        mainHandler.postDelayed(deadline, LOAD_TIMEOUT_MS)
        return null
    }

    private fun waitBeforeRetry(uri: String) {
        if (pushedOut.size >= MAX_PUSHED_OUT) pushedOut.clear()
        pushedOut[uri] = SystemClock.elapsedRealtime()
    }

    /** Forgets everything, including loads still in flight. */
    fun clear() {
        generation++
        pending.clear()
        results.clear()
        pushedOut.clear()
    }

    private fun decode(uri: String): Bitmap? = try {
        val parsed = Uri.parse(uri)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(parsed)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        val longest = max(bounds.outWidth, bounds.outHeight)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || longest > MAX_SOURCE_SIDE) {
            null
        } else {
            var sample = 1
            while (longest / (sample * 2) >= MediaArtwork.MAX_SIDE) sample *= 2
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            resolver.openInputStream(parsed)
                ?.use { BitmapFactory.decodeStream(it, null, options) }
                ?.let(MediaArtwork::bounded)
        }
    } catch (_: IOException) {
        null
    } catch (_: RuntimeException) {
        // Includes SecurityException: the player did not grant access to its artwork.
        null
    } catch (_: OutOfMemoryError) {
        null
    }

    companion object {
        const val MAX_ENTRIES = 6
        const val MAX_PUSHED_OUT = 32
        const val RELOAD_AFTER_MS = 60_000L
        const val MAX_SOURCE_SIDE = 8_192
        const val MAX_LOADS = 3
        const val IDLE_SECONDS = 30L
        const val LOAD_TIMEOUT_MS = 3_000L
    }
}
