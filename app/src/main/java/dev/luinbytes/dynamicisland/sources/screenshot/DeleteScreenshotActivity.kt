package dev.luinbytes.dynamicisland.sources.screenshot

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.os.Build
import android.os.Bundle
import dev.luinbytes.dynamicisland.core.IslandLog

/**
 * An empty, see through screen whose only job is to show Android's own prompt to delete a
 * screenshot. Android asks before an app deletes another app's picture, and shows that prompt
 * only for a screen, never for the Island's window, which is why this exists at all.
 *
 * It draws nothing and keeps nothing. Android deletes the picture itself once the user says
 * yes. This screen only hears how the prompt ended, says so in the log, and leaves.
 */
class DeleteScreenshotActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        noAnimation()
        // Brought back by the system: the prompt, if it is still up, finishes without this screen.
        if (savedInstanceState != null) {
            IslandLog.log("screenshot", "delete prompt screen came back with nothing to wait for, closed")
            finish()
            return
        }
        val prompt = prompt(intent)
        if (prompt == null) {
            IslandLog.log("screenshot", "delete prompt screen started without a prompt, closed")
            finish()
            return
        }
        try {
            startIntentSenderForResult(prompt.intentSender, REQUEST, null, 0, 0, 0)
        } catch (error: IntentSender.SendIntentException) {
            end("the prompt could not be shown: ${error.javaClass.simpleName}")
        } catch (error: RuntimeException) {
            end("the prompt could not be shown: ${error.javaClass.simpleName}")
        }
    }

    @Deprecated("The platform result callback, which a plain Activity still uses.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST) end(if (resultCode == RESULT_OK) "deleted" else "kept: the user said no")
    }

    private fun end(why: String) {
        IslandLog.log("screenshot", "delete prompt ended: $why")
        finish()
        noAnimation()
    }

    private fun noAnimation() {
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    companion object {
        private const val REQUEST = 1
        private const val EXTRA_PROMPT = "dev.luinbytes.dynamicisland.extra.DELETE_PROMPT"

        /** Starts this screen for [prompt], from the application context. */
        fun intent(context: Context, prompt: PendingIntent): Intent =
            Intent(context, DeleteScreenshotActivity::class.java)
                .putExtra(EXTRA_PROMPT, prompt)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)

        internal fun prompt(intent: Intent?): PendingIntent? = when {
            intent == null -> null
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> intent.getParcelableExtra(EXTRA_PROMPT, PendingIntent::class.java)
            else -> @Suppress("DEPRECATION") intent.getParcelableExtra(EXTRA_PROMPT)
        }
    }
}
