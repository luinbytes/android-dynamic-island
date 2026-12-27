package dev.luinbytes.dynamicisland.core

import android.animation.ValueAnimator
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * What the phone itself says about motion. [reduced]: animations are turned off, by "Remove
 * animations" in Android's accessibility settings, an animator scale of zero in the developer
 * options, or a Battery Saver that disables animators. The Island then moves at least as calmly
 * as [IslandMotion.REDUCED]. [powerSave]: Battery Saver is on, which makes the Island still
 * when the user asked for that. The stored choice is never rewritten: see [frameSettings].
 *
 * Android has no flag of its own for this. Two readings are needed, because each misses a case:
 * the animator scale setting does not move under Battery Saver, and
 * [ValueAnimator.areAnimatorsEnabled] is only fed once the process has a window, so at start
 * it can still say "enabled" on a phone with animations removed.
 */
object SystemMotion {
    private val handler = Handler(Looper.getMainLooper())
    private var appContext: Context? = null

    /** True while the phone has animations turned off. Compose state: the Colour and motion page follows it. */
    var reduced by mutableStateOf(false)
        private set

    /** True while Battery Saver is on. Compose state: the Colour and motion page follows it. */
    var powerSave by mutableStateOf(false)
        private set

    /** Called each time [reduced] or [powerSave] changes. Set once, by the process owner. */
    @Volatile
    var onChange: (() -> Unit)? = null

    private var scaleListener: Any? = null

    private val observer = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) = refresh()
    }

    private val saverReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refresh()
    }

    /** Takes the first reading and starts watching for changes. Safe to call more than once. */
    fun start(context: Context) {
        if (appContext != null) return
        val app = context.applicationContext
        appContext = app
        try {
            app.contentResolver.registerContentObserver(
                Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),
                false,
                observer,
            )
        } catch (error: RuntimeException) {
            IslandLog.log("settings", "system animations are not being watched: ${IslandLog.failure(error)}")
        }
        try {
            val filter = IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            // Sent by the system only, so nothing needs to be exported.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                app.registerReceiver(saverReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                app.registerReceiver(saverReceiver, filter)
            }
        } catch (error: RuntimeException) {
            IslandLog.log("settings", "battery saver is not being watched: ${IslandLog.failure(error)}")
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                // The only signal for a Battery Saver that disables animators: no setting moves.
                val listener = ValueAnimator.DurationScaleChangeListener { handler.post { refresh() } }
                // The platform keeps listeners weakly, so this one is held here for the life of the process.
                scaleListener = listener
                ValueAnimator.registerDurationScaleChangeListener(listener)
            } catch (error: RuntimeException) {
                IslandLog.log("settings", "animator scale changes are not being watched: ${IslandLog.failure(error)}")
            }
        }
        refresh(first = true)
    }

    /** Reads the phone's state again. Three cheap reads, so it is called freely; a no-op before [start]. */
    fun refresh() = refresh(first = false)

    private fun refresh(first: Boolean) {
        val context = appContext ?: return
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { refresh(first) }
            return
        }
        val scale = try {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        } catch (_: RuntimeException) {
            1f
        }
        val animators = try {
            ValueAnimator.areAnimatorsEnabled()
        } catch (_: RuntimeException) {
            true
        }
        val saver = try {
            context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
        } catch (_: RuntimeException) {
            false
        }
        val next = systemReduced(scale, animators)
        if (next == reduced && saver == powerSave && !first) return
        val changed = next != reduced || saver != powerSave
        reduced = next
        powerSave = saver
        IslandLog.log("settings", "system animations enabled=${!next} scale=$scale animators=$animators batterySaver=$saver")
        if (changed) onChange?.invoke()
    }

    /** Animations are off when the animator scale is zero or the platform says animators are disabled. */
    internal fun systemReduced(scale: Float, animatorsEnabled: Boolean): Boolean = scale == 0f || !animatorsEnabled

    /** Why the Island moves as Reduced although Full is chosen on the Colour and motion page. */
    const val FORCED_NOTE = "Reduced for now, because animations are turned off in Android settings"

    /** Stands in for the phone's state in tests. */
    internal fun setForTest(reduced: Boolean, powerSave: Boolean = false) {
        this.reduced = reduced
        this.powerSave = powerSave
    }
}

/**
 * The settings a frame is drawn with: the user's own, with [IslandSettings.motion] made as calm
 * as the phone asks for. Animations turned off in Android make it at least Reduced, and Battery
 * Saver makes it Still when [IslandSettings.stillWithBatterySaver] is on. Nothing else changes,
 * and nothing is stored.
 */
internal fun frameSettings(settings: IslandSettings, systemReduced: Boolean, powerSave: Boolean): IslandSettings {
    val floor = when {
        powerSave && settings.stillWithBatterySaver -> IslandMotion.STILL
        systemReduced -> IslandMotion.REDUCED
        else -> IslandMotion.FULL
    }
    val motion = maxOf(settings.motion, floor)
    // With nothing to change, the very same object goes through, so nothing is redrawn for it.
    return if (motion == settings.motion) settings else settings.copy(motion = motion)
}
