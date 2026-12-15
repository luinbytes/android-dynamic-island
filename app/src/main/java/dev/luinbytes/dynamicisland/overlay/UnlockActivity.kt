package dev.luinbytes.dynamicisland.overlay

import android.app.Activity
import android.app.KeyguardManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import dev.luinbytes.dynamicisland.IslandRuntime
import dev.luinbytes.dynamicisland.core.IslandLog

/**
 * An empty, see through screen whose only job is to ask Android for its own unlock prompt: the
 * PIN, pattern or fingerprint the phone already uses. Android only shows that prompt to a
 * screen, never to a service, which is why this exists at all.
 *
 * It draws nothing, reads nothing and keeps nothing. What happens after the unlock waits in
 * [IslandRuntime], as IDs. This screen tells it how the prompt ended and leaves, on every path:
 * unlocked, backed out of, refused by the phone, left in the background, or after
 * [IslandRuntime.UNLOCK_TIMEOUT_MS] with no answer.
 */
class UnlockActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private var done = false
    private val giveUp = Runnable { end(false, "the prompt was not answered in time") }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        noAnimation()
        // Brought back by the system after the process died, or started with nothing to do.
        if (savedInstanceState != null || !IslandRuntime.awaitingUnlock) {
            IslandLog.log("unlock", "prompt screen had nothing to wait for, closed")
            done = true
            finish()
            return
        }
        IslandRuntime.onUnlockPromptShown()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                setShowWhenLocked(true)
            } else {
                @Suppress("DEPRECATION")
                window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
            }
            val keyguard = getSystemService(KeyguardManager::class.java)
            if (keyguard == null) {
                end(false, "no keyguard service")
                return
            }
            if (!keyguard.isKeyguardLocked) {
                // Unlocked between the tap and now, by a fingerprint for one.
                end(true, "already unlocked")
                return
            }
            handler.postDelayed(giveUp, IslandRuntime.UNLOCK_TIMEOUT_MS)
            keyguard.requestDismissKeyguard(
                this,
                object : KeyguardManager.KeyguardDismissCallback() {
                    override fun onDismissSucceeded() = end(true, "unlocked")
                    override fun onDismissCancelled() = end(false, "the user backed out")
                    override fun onDismissError() = end(false, "the phone refused the prompt")
                },
            )
        } catch (error: RuntimeException) {
            end(false, "prompt failed: ${error.javaClass.simpleName}")
        }
    }

    /** Sent to the background: the screen went off, or the user went elsewhere. */
    override fun onStop() {
        super.onStop()
        end(false, "the prompt screen left the foreground")
    }

    override fun onDestroy() {
        handler.removeCallbacks(giveUp)
        super.onDestroy()
        end(false, "the prompt screen was closed")
    }

    /** Reports how the prompt ended, once, and leaves. */
    private fun end(succeeded: Boolean, why: String) {
        if (done) return
        done = true
        handler.removeCallbacks(giveUp)
        // Leave first: what runs after the unlock may open another app over this screen.
        if (!isFinishing) finish()
        noAnimation()
        IslandRuntime.onUnlockResult(succeeded, why)
    }

    private fun noAnimation() {
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
