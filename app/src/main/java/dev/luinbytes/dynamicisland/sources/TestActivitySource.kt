package dev.luinbytes.dynamicisland.sources

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import dev.luinbytes.dynamicisland.MainActivity
import dev.luinbytes.dynamicisland.core.DiagnosticLine
import dev.luinbytes.dynamicisland.core.IslandAdapter
import dev.luinbytes.dynamicisland.core.IslandLifecycle
import dev.luinbytes.dynamicisland.core.IslandLog
import dev.luinbytes.dynamicisland.core.IslandSource
import dev.luinbytes.dynamicisland.core.IslandSourceKind
import dev.luinbytes.dynamicisland.core.IslandStateEngine
import dev.luinbytes.dynamicisland.ui.scene.IslandSamples

/**
 * The activity behind "Show a test activity" on the Home tab: one made up activity that lasts a
 * minute, so the pill, the card and the gestures can be tried without music or another app.
 * It lives in memory only and ends itself; nothing is scheduled, stored or announced.
 */
object TestActivitySource : IslandAdapter {
    override val idPrefix = "test"

    /** The test activity ends itself. */
    override val actionsSettleInstantly = true
    const val SOURCE_ID = "test:activity"
    const val ACTION_END = "end"
    private const val PUBLISHER = "dev.luinbytes.dynamicisland"

    private val handler = Handler(Looper.getMainLooper())
    private val expire = Runnable { end("its minute is over") }
    private var appContext: Context? = null
    private var revision = 0L

    /** When the showing activity ends, on the clock that keeps counting while the phone sleeps. Null when none shows. */
    internal var endsAt: Long? = null
        private set

    val showing: Boolean get() = endsAt != null

    override fun start(context: Context) {
        appContext = context.applicationContext
    }

    /** Shows the test activity, or starts its minute again when it is already there. */
    fun show(now: Long = SystemClock.elapsedRealtime()) {
        val end = now + IslandSamples.TEST_ACTIVITY_MS
        endsAt = end
        revision++
        IslandLog.log("test", "test activity shown for ${IslandSamples.TEST_ACTIVITY_MS}ms")
        IslandStateEngine.upsert(
            IslandSource(
                id = SOURCE_ID,
                kind = IslandSourceKind.PROGRESS,
                lifecycle = IslandLifecycle.ACTIVE,
                revision = revision,
                publisherId = PUBLISHER,
                startedAtMillis = now,
                content = IslandSamples.testActivity(now),
            ),
        )
        // The button asks for it by name, so an earlier swipe does not keep it away.
        IslandStateEngine.setHidden(SOURCE_ID, false)
        handler.removeCallbacks(expire)
        handler.postDelayed(expire, IslandSamples.TEST_ACTIVITY_MS)
    }

    /** Ends the test activity. False when none was showing. */
    fun end(why: String): Boolean {
        if (endsAt == null) return false
        endsAt = null
        handler.removeCallbacks(expire)
        IslandLog.log("test", "test activity ended: $why")
        // Discarded, not removed: the same ID is shown again by the next press of the button.
        IslandStateEngine.discard(SOURCE_ID)
        return true
    }

    override fun performAction(sourceId: String, actionId: String): Boolean =
        sourceId == SOURCE_ID && actionId == ACTION_END && end("End was pressed")

    override fun open(sourceId: String): Boolean {
        val context = appContext ?: return false
        if (sourceId != SOURCE_ID || !showing) return false
        return try {
            context.startActivity(
                Intent(context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            )
            true
        } catch (_: RuntimeException) {
            false
        }
    }

    /** A handler does not count while the phone sleeps, so the minute is checked against the clock again. */
    override fun onScreenOn() = checkExpiry()

    internal fun checkExpiry(now: Long = SystemClock.elapsedRealtime()) {
        val end = endsAt ?: return
        if (now >= end) end("its minute passed while the screen was off")
    }

    override fun diagnostics(): List<DiagnosticLine> =
        if (showing) listOf(DiagnosticLine("Test activity", "showing")) else emptyList()
}
