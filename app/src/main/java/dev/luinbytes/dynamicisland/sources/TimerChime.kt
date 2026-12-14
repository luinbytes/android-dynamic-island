package dev.luinbytes.dynamicisland.sources

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Handler
import android.os.Looper

/** Plays the device's own notification sound once when a timer ends. Silent in silent mode. */
internal object TimerChime {
    private val handler = Handler(Looper.getMainLooper())
    private var current: Ringtone? = null

    fun play(context: Context) {
        try {
            val audio = context.getSystemService(AudioManager::class.java)
            if (audio?.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION) ?: return
            val ringtone = RingtoneManager.getRingtone(context.applicationContext, uri) ?: return
            ringtone.audioAttributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            stop()
            current = ringtone
            ringtone.play()
            handler.postDelayed(::stop, 6_000L)
        } catch (_: RuntimeException) {
            // A missing or unreadable sound is not worth surfacing.
        }
    }

    private fun stop() {
        handler.removeCallbacksAndMessages(null)
        try {
            current?.stop()
        } catch (_: RuntimeException) {
            // Already released.
        }
        current = null
    }
}
