package dev.luinbytes.dynamicisland.core

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.snapshots.Snapshot
import dev.luinbytes.dynamicisland.IslandRuntime
import dev.luinbytes.dynamicisland.overlay.IslandOverlay
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/**
 * A rolling record of what the Island decided and why, kept in memory only, for the
 * "Copy debug report" button on the Setup screen.
 *
 * It is deliberately chatty about state (which activity, which presentation, why the overlay is
 * or is not showing) and silent about content: titles, message text and artwork never go in.
 * Sources are identified by ID, kind and publishing package only. Nothing is written to disk
 * and nothing leaves the phone unless the user pastes the report somewhere.
 */
object IslandLog {
    private const val TAG = "IslandLog"
    private const val CAPACITY = 1500
    private val lines = ArrayDeque<String>(CAPACITY)
    private val clock = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    private val handler = Handler(Looper.getMainLooper())
    private var started = false
    private var lastEngine = ""
    private var lastHost = ""
    private var hostCheckPosted = false

    /** Adds one line. Safe from any thread. [message] must not contain notification text. */
    fun log(area: String, message: String) {
        val line = synchronized(lines) {
            val stamped = "${clock.format(Date())} +${SystemClock.elapsedRealtime()} [$area] $message"
            if (lines.size >= CAPACITY) lines.removeFirst()
            lines.addLast(stamped)
            stamped
        }
        Log.d(TAG, line)
    }

    /** Starts recording engine and overlay changes. Call once, on the main thread. */
    fun start() {
        if (started) return
        started = true
        log("app", "process started, ${device()}")
        IslandStateEngine.addListener { snapshot -> onEngine(snapshot) }
        // Overlay status, lock state and settings are Compose state: one observer sees them all.
        Snapshot.registerApplyObserver { _, _ ->
            if (!hostCheckPosted) {
                hostCheckPosted = true
                handler.post {
                    hostCheckPosted = false
                    onHost()
                }
            }
        }
        onEngine(IslandStateEngine.snapshot)
        onHost()
    }

    private fun onEngine(snapshot: IslandSnapshot) {
        val text = describe(snapshot)
        if (text == lastEngine) return
        lastEngine = text
        log("engine", text)
    }

    private fun onHost() {
        val status = IslandOverlay.status
        val settings = IslandSettingsStore.settings
        val text = "showing=${status.showing} reason=\"${status.reason}\" geometry=\"${status.geometry}\" " +
            "screenOn=${IslandRuntime.screenOn} locked=${IslandRuntime.deviceLocked} " +
            "enabled=${settings.enabled} layer=${settings.layer}"
        if (text == lastHost) return
        lastHost = text
        log("overlay", text)
    }

    private fun describe(snapshot: IslandSnapshot): String {
        val sources = snapshot.sourcesById.values.joinToString("; ") { source ->
            "${source.id} kind=${source.kind} life=${source.lifecycle} prio=${source.priority} " +
                "rev=${source.revision} by=${source.publisherId} template=${source.content.template}"
        }
        return "v${snapshot.version} presentation=${snapshot.presentation} selected=${snapshot.selectedId} " +
            "expanded=${snapshot.expandedSourceId} visible=${snapshot.visibleIds} hidden=${snapshot.hiddenIds} " +
            "queued=${snapshot.queuedCount} alert=${snapshot.alert?.id} alertOpened=${snapshot.alertOpened} " +
            "sources=[${sources}]"
    }

    private fun device(): String =
        "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"

    /** Everything needed to see what went wrong, as plain text. Never contains notification text. */
    fun report(context: Context): String = buildString {
        val version = try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
        } catch (_: Exception) {
            ""
        }
        appendLine("Island debug report")
        appendLine("Taken ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date())}")
        appendLine("App $version, ${device()}")
        appendLine()
        appendLine("== Now ==")
        appendLine(lastHost)
        appendLine(describe(IslandStateEngine.snapshot))
        appendLine()
        appendLine("== Settings ==")
        appendLine(IslandSettingsStore.settings.toString())
        appendLine()
        appendLine("== Diagnostics ==")
        for (line in IslandRuntime.diagnostics()) appendLine("${line.label}: ${line.value}")
        appendLine()
        val copy = synchronized(lines) { lines.toList() }
        appendLine("== Log, oldest first (${copy.size} lines) ==")
        copy.forEach(::appendLine)
    }

    /** Puts [report] on the clipboard. Returns false when the clipboard refused it. */
    fun copyReport(context: Context): Boolean = try {
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        clipboard.setPrimaryClip(ClipData.newPlainText("Island debug report", report(context)))
        log("app", "debug report copied")
        true
    } catch (error: RuntimeException) {
        Log.w(TAG, "Could not copy the report", error)
        false
    }
}
