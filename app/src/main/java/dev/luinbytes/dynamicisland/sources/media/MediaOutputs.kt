package dev.luinbytes.dynamicisland.sources.media

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import dev.luinbytes.dynamicisland.core.IslandLog

/**
 * Where the phone's own media sound goes right now: its speaker, headphones, a speaker. Asked of
 * the audio system, which needs no permission. It never looks at what plays, and playback on
 * another device is not this class's business: see [OutputRoute.Casting].
 *
 * Main thread only.
 */
internal class MediaOutputs(context: Context, private val onChanged: () -> Unit) {
    private val audioManager = context.applicationContext.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var started = false
    private var registered = false
    private var cached: OutputRoute? = null
    private var cachedAt = 0L
    private var loggedFailure = false

    private val callback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) = changed()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) = changed()

        private fun changed() {
            invalidate()
            if (started) onChanged()
        }
    }

    fun start() {
        if (started) return
        started = true
        invalidate()
        try {
            audioManager?.registerAudioDeviceCallback(callback, handler)
            registered = audioManager != null
        } catch (_: RuntimeException) {
            registered = false
        }
        IslandLog.log("media", "output watch on listening=$registered exact=${Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU}")
    }

    fun stop() {
        if (!started) return
        started = false
        invalidate()
        if (registered) {
            try {
                audioManager?.unregisterAudioDeviceCallback(callback)
            } catch (_: RuntimeException) {
                // The audio service may be restarting; there is nothing left to detach.
            }
            registered = false
        }
    }

    /** Forget what was read, so the next [current] asks again. */
    fun invalidate() {
        cached = null
    }

    /**
     * The output in use. Asked again at most every [MAX_AGE_MS], because this is read every time
     * a player reports its position; a change of devices asks again at once.
     */
    fun current(): OutputRoute {
        val now = SystemClock.elapsedRealtime()
        cached?.let { if (now - cachedAt < MAX_AGE_MS) return it }
        val route = read()
        cached = route
        cachedAt = now
        return route
    }

    private fun read(): OutputRoute {
        val audio = audioManager ?: return OutputRoute.Phone
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                // The real route for media, straight from the audio system.
                val device = audio.getAudioDevicesForAttributes(MEDIA).firstOrNull()
                if (device == null) OutputRoute.Phone else describe(device)
            } else {
                // Older Android cannot be asked. See MediaRoute.pickLegacy for what is safe to say.
                MediaRoute.pickLegacy(audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter { it.isSink }.map(::describe))
            }
        } catch (failed: RuntimeException) {
            if (!loggedFailure) {
                loggedFailure = true
                IslandLog.log("media", "output could not be read: ${failed.javaClass.name}")
            }
            OutputRoute.Phone
        }
    }

    private fun describe(device: AudioDeviceInfo): OutputRoute =
        MediaRoute.describeOutput(device.type, device.productName?.toString(), Build.MODEL)

    private companion object {
        const val MAX_AGE_MS = 2_000L
        val MEDIA: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
    }
}
