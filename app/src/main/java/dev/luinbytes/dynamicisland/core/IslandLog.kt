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
import java.lang.reflect.Modifier
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * A rolling record of what the Island decided and why, kept in memory only, for the
 * "Copy debug report" button on the Setup screen.
 *
 * It is deliberately chatty about state (which activity, which presentation, why the overlay is
 * or is not showing) and silent about content: titles, message text, names and artwork never go
 * in. Sources are identified by ID, kind and publishing package only, and a notification by a
 * short hash of its key ([keyHash], [ref]). Nothing is written to disk and nothing leaves the
 * phone unless the user pastes the report somewhere.
 *
 * Adding a line is cheap: two clock reads and four array stores under a lock. Nothing is
 * formatted until a report is asked for, and a line that repeats the one before it only bumps a
 * counter. Callers still build the message string, so nothing on a per frame path may call this:
 * log where a drag starts and ends, not while it moves.
 */
object IslandLog {
    private const val TAG = "IslandLog"

    /** How many lines are kept. Older ones are overwritten. */
    const val CAPACITY = 3000

    private val lock = Any()
    private val wallAt = LongArray(CAPACITY)
    private val elapsedAt = LongArray(CAPACITY)
    private val lastElapsedAt = LongArray(CAPACITY)
    private val areas = arrayOfNulls<String>(CAPACITY)
    private val messages = arrayOfNulls<String>(CAPACITY)
    private val repeats = IntArray(CAPACITY)
    private var next = 0
    private var count = 0

    /** Different in every process, so a key hash means nothing outside the report it is in. */
    private val salt = System.nanoTime().toInt()

    private val handler by lazy { Handler(Looper.getMainLooper()) }
    private var started = false
    private var lastEngine = ""
    private var lastHost = ""
    private var hostCheckPosted = false

    /**
     * Adds one line. Safe from any thread. [message] must not contain anything a notification
     * says: IDs, kinds, package names, numbers and reasons only.
     */
    fun log(area: String, message: String) {
        val wall = System.currentTimeMillis()
        val elapsed = SystemClock.elapsedRealtime()
        synchronized(lock) {
            if (count > 0) {
                val last = if (next == 0) CAPACITY - 1 else next - 1
                if (areas[last] == area && messages[last] == message) {
                    repeats[last]++
                    lastElapsedAt[last] = elapsed
                    return
                }
            }
            wallAt[next] = wall
            elapsedAt[next] = elapsed
            lastElapsedAt[next] = elapsed
            areas[next] = area
            messages[next] = message
            repeats[next] = 0
            next = if (next == CAPACITY - 1) 0 else next + 1
            if (count < CAPACITY) count++
        }
        // Off unless asked for with "adb shell setprop log.tag.IslandLog DEBUG".
        if (Log.isLoggable(TAG, Log.DEBUG)) Log.d(TAG, "[$area] $message")
    }

    /** The lines held right now, oldest first, as they appear in a report. */
    fun lines(): List<String> = synchronized(lock) {
        val clock = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
        val stamp = Date()
        val start = if (count < CAPACITY) 0 else next
        List(count) { offset ->
            val index = (start + offset) % CAPACITY
            stamp.time = wallAt[index]
            val repeated = if (repeats[index] > 0) {
                " (and ${repeats[index]} more the same, last at +${lastElapsedAt[index]})"
            } else {
                ""
            }
            "${clock.format(stamp)} +${elapsedAt[index]} [${areas[index]}] ${messages[index]}$repeated"
        }
    }

    /** Forgets every line. */
    fun clear() = synchronized(lock) {
        areas.fill(null)
        messages.fill(null)
        next = 0
        count = 0
    }

    // region What may be said about a notification

    /** A short stand in for a notification key, which can carry a chat or a contact ID in its tag. */
    fun keyHash(key: String?): String {
        if (key == null) return "#none"
        var hash = (key.hashCode() xor salt) * -0x61c88647
        hash = hash xor (hash ushr 15)
        return "#" + Integer.toHexString(hash).padStart(8, '0')
    }

    /**
     * A source or alert ID as it may be logged. The IDs of other apps' notifications are built
     * from the notification key, so those keep their prefix and get the key's hash.
     */
    fun ref(id: String?): String {
        if (id == null) return "none"
        if (!id.startsWith("notif")) return id
        val colon = id.indexOf(':')
        if (colon < 0) return id
        return id.substring(0, colon + 1) + keyHash(id.substring(colon + 1))
    }

    // endregion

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
        // Versions and revisions move with every tick of a download or a track; only a change
        // in what is showing is worth a line.
        val text = describe(snapshot, counters = false)
        if (text == lastEngine) return
        lastEngine = text
        log("engine", "v${snapshot.version} $text")
    }

    private fun onHost() {
        val status = IslandOverlay.status
        val settings = IslandSettingsStore.settings
        val text = "showing=${status.showing} reason=\"${status.reason}\" geometry=\"${status.geometry}\" " +
            "screenOn=${IslandRuntime.screenOn} locked=${IslandRuntime.deviceLocked} " +
            "listener=${IslandRuntime.listenerConnected} enabled=${settings.enabled} layer=${settings.layer}"
        if (text == lastHost) return
        lastHost = text
        log("status", text)
    }

    /** The snapshot without a word of its content: IDs, kinds, packages and numbers. */
    internal fun describe(snapshot: IslandSnapshot, counters: Boolean = true): String {
        val sources = snapshot.sourcesById.values.joinToString("; ") { source ->
            "${ref(source.id)} kind=${source.kind} life=${source.lifecycle} prio=${source.priority} " +
                (if (counters) "rev=${source.revision} " else "") +
                "by=${source.publisherId} template=${source.content.template} " +
                "actions=${source.content.actions.size}"
        }
        val alert = snapshot.alert
        return (if (counters) "v${snapshot.version} " else "") + "presentation=${snapshot.presentation} selected=${ref(snapshot.selectedId)} " +
            "origin=${snapshot.selectionOrigin} expanded=${ref(snapshot.expandedSourceId)} " +
            "visible=${snapshot.visibleIds.map(::ref)} hidden=${snapshot.hiddenIds.map(::ref)} " +
            "queued=${snapshot.queuedCount} alert=${ref(alert?.id)} alertFor=${ref(alert?.sourceId)} " +
            "alertMs=${alert?.durationMillis ?: 0} alertOpened=${snapshot.alertOpened} sources=[$sources]"
    }

    /** Every setting, with the app lists reduced to how many apps are in them. */
    internal fun describe(settings: IslandSettings): String =
        settings.copy(blockedPackages = emptySet(), alwaysShowPackages = emptySet()).toString()
            .replace("blockedPackages=[]", "blockedPackages=${settings.blockedPackages.size} apps")
            .replace("alwaysShowPackages=[]", "alwaysShowPackages=${settings.alwaysShowPackages.size} apps")

    /** Which settings differ, as "name old to new". A list of apps is given as a count only. */
    internal fun describeChange(previous: IslandSettings, current: IslandSettings): String {
        val out = StringBuilder()
        for (field in IslandSettings::class.java.declaredFields) {
            if (Modifier.isStatic(field.modifiers) || field.isSynthetic) continue
            val (before, after) = try {
                field.isAccessible = true
                field.get(previous) to field.get(current)
            } catch (_: Exception) {
                continue
            }
            if (before == after) continue
            if (out.isNotEmpty()) out.append(", ")
            out.append(field.name).append(' ').append(shown(before)).append(" to ").append(shown(after))
        }
        return out.toString()
    }

    private fun shown(value: Any?): String = if (value is Collection<*>) "${value.size} apps" else value.toString()

    private fun device(): String =
        "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"

    /** Everything needed to see what went wrong, as plain text. Never contains notification text. */
    fun report(context: Context): String {
        val version = try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
        } catch (_: Exception) {
            ""
        }
        val display = try {
            IslandOverlay.debugLines()
        } catch (error: RuntimeException) {
            listOf("unavailable: ${error.javaClass.simpleName}")
        }
        return buildReport(
            header = listOf(
                "Taken ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date())}, " +
                    "+${SystemClock.elapsedRealtime()}",
                "App $version, ${device()}",
            ),
            now = lastHost,
            snapshot = IslandStateEngine.snapshot,
            settings = IslandSettingsStore.settings,
            display = display,
            diagnostics = IslandRuntime.diagnostics(),
        )
    }

    /** The report itself, from values, so it can be checked without a phone. */
    internal fun buildReport(
        header: List<String>,
        now: String,
        snapshot: IslandSnapshot,
        settings: IslandSettings,
        display: List<String>,
        diagnostics: List<DiagnosticLine>,
    ): String = buildString {
        appendLine("Island debug report")
        header.forEach(::appendLine)
        appendLine()
        appendLine("== Now ==")
        appendLine(now)
        appendLine(describe(snapshot))
        appendLine()
        appendLine("== Display and layout ==")
        display.forEach(::appendLine)
        appendLine()
        appendLine("== Settings ==")
        appendLine(describe(settings))
        appendLine()
        appendLine("== Diagnostics ==")
        for (line in diagnostics) appendLine("${line.label}: ${line.reportValue ?: line.value}")
        appendLine()
        val copy = lines()
        appendLine("== Log, oldest first (${copy.size} lines, at most $CAPACITY kept) ==")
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
        log("app", "debug report copy failed: ${error.javaClass.simpleName}")
        false
    }

    /** A whole number of pixels is all a rectangle in a log needs. */
    fun px(value: Float): Int = value.roundToInt()
}
