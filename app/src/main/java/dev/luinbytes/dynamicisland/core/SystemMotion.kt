package dev.luinbytes.dynamicisland.core

import android.animation.ValueAnimator
import android.content.Context
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Whether the phone itself has animations turned off: "Remove animations" in Android's
 * accessibility settings, an animator scale of zero in the developer options, or a Battery
 * Saver that disables animators. The Island then draws as if its own Reduce motion switch
 * were on. The stored switch is never rewritten: see [frameSettings].
 *
 * Android has no flag of its own for this. Two readings are needed, because each misses a case:
 * the animator scale setting does not move under Battery Saver, and
 * [ValueAnimator.areAnimatorsEnabled] is only fed once the process has a window, so at start
 * it can still say "enabled" on a phone with animations removed.
 */
object SystemMotion {
    private val handler = Handler(Looper.getMainLooper())
    private var appContext: Context? = null

    /** True while the phone has animations turned off. Compose state: the Look screen follows it. */
    var reduced by mutableStateOf(false)
        private set

    /** Called with the new value each time [reduced] changes. Set once, by the process owner. */
    @Volatile
    var onChange: ((Boolean) -> Unit)? = null

    private var scaleListener: Any? = null

    private val observer = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) = refresh()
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

    /** Reads the phone's state again. Two cheap reads, so it is called freely; a no-op before [start]. */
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
        val next = systemReduced(scale, animators)
        if (next == reduced && !first) return
        val changed = next != reduced
        reduced = next
        IslandLog.log("settings", "system animations enabled=${!next} scale=$scale animators=$animators")
        if (changed) onChange?.invoke(next)
    }

    /** Animations are off when the animator scale is zero or the platform says animators are disabled. */
    internal fun systemReduced(scale: Float, animatorsEnabled: Boolean): Boolean = scale == 0f || !animatorsEnabled

    /** Why the Look screen's Reduce motion switch is on and cannot be moved. */
    const val FORCED_NOTE = "On because animations are turned off in Android settings"

    /** Stands in for the phone's state in tests. */
    internal fun setForTest(value: Boolean) {
        reduced = value
    }
}

/**
 * The settings a frame is drawn with: the user's own, with Reduce motion on as well whenever
 * the phone has animations turned off. Nothing else changes, and nothing is stored.
 */
internal fun frameSettings(settings: IslandSettings, systemReduced: Boolean): IslandSettings =
    if (systemReduced && !settings.reduceMotion) settings.copy(reduceMotion = true) else settings
