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
import dev.luinbytes.dynamicisland.overlay.OverlayStatus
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
 * log where a drag starts and ends, not while it moves. The log holds itself to the same rule:
 * what it watches by itself ([start]) is compared as values first, and a line is only put
 * together once something it says has changed.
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

    /** The snapshot the last "engine" line was weighed against. Always the newest one published. */
    private var lastEngine: IslandSnapshot? = null
    private var lastHost = ""
    private var lastHostState: HostState? = null

    /**
     * The Compose state objects [readHost] read last time: the only ones whose change can alter
     * the "status" line. Every other state write in the process, which is every frame of every
     * animation, is none of this log's business.
     */
    @Volatile
    private var hostStates: Array<Any> = emptyArray()

    @Volatile
    private var hostCheckPosted = false

    /** What the "status" line says, as values that cost nothing to compare. */
    internal data class HostState(
        val status: OverlayStatus,
        val screenOn: Boolean,
        val locked: Boolean,
        val listener: Boolean,
        val enabled: Boolean,
        val layer: IslandLayer,
    )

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

    /** Every `Notification.CATEGORY_*` the platform defines, the ones for cars and other system apps included. */
    private val platformCategories = setOf(
        "call", "navigation", "msg", "email", "event", "promo", "alarm", "progress", "social", "err",
        "transport", "sys", "service", "recommendation", "status", "reminder", "workout",
        "location_sharing", "stopwatch", "missed_call", "voicemail",
        "car_emergency", "car_warning", "car_information",
    )

    /**
     * A notification's category as it may be logged. The category is a string the posting app
     * chooses, and nothing stops an app from putting a name or a chat title in it, so only the
     * platform's own values are written out. Anything else is "custom".
     */
    fun category(value: String?): String = when {
        value == null -> "none"
        value in platformCategories -> value
        else -> "custom"
    }

    /**
     * An exception as it may be logged: its class in full and the start of its message. The
     * message is the system's own words about a window or a permission, cut short because a long
     * one can go on to quote whatever it was handed.
     */
    fun failure(error: Throwable): String {
        val message = error.message.orEmpty().take(FAILURE_MESSAGE_CHARS)
        return if (message.isEmpty()) error.javaClass.name else "${error.javaClass.name}: $message"
    }

    private const val FAILURE_MESSAGE_CHARS = 80

    // endregion

    /** Starts recording engine and overlay changes. Call once, on the main thread. */
    fun start() {
        if (started) return
        started = true
        log("app", "process started, ${device()}")
        IslandStateEngine.addListener { snapshot -> onEngine(snapshot) }
        // Overlay status, lock state and settings are Compose state: one observer sees them all.
        // It is told of every state write in the process, so it has to be next to free: see
        // [hostChanged]. Only a write to one of the few states the status line reads posts.
        Snapshot.registerApplyObserver { changed, _ ->
            if (!hostCheckPosted && hostChanged(changed)) {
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

    /**
     * True when [changed], the state objects one snapshot apply wrote to, holds one the status
     * line reads. This runs for every animation frame anywhere in the app: a handful of set
     * lookups, nothing allocated, nothing read, nothing posted.
     */
    internal fun hostChanged(changed: Set<Any>): Boolean {
        val watched = hostStates
        // Nothing was seen being read, which cannot be right: check rather than go deaf.
        if (watched.isEmpty()) return true
        for (state in watched) if (state in changed) return true
        return false
    }

    internal fun onEngine(snapshot: IslandSnapshot) {
        // Versions and revisions move with every tick of a download or a track; only a change
        // in what is showing is worth a line, and only then is the line put together.
        val previous = lastEngine
        lastEngine = snapshot
        if (previous != null && sameForLog(previous, snapshot)) return
        log("engine", "v${snapshot.version} ${describe(snapshot, counters = false)}")
    }

    /**
     * True when [describe] without counters would say the same of both, found out by comparing
     * the fields it prints and not by printing them. Has to stay in step with [describe].
     */
    internal fun sameForLog(a: IslandSnapshot, b: IslandSnapshot): Boolean {
        if (a === b) return true
        if (a.presentation != b.presentation || a.selectedId != b.selectedId ||
            a.selectionOrigin != b.selectionOrigin || a.expandedSourceId != b.expandedSourceId ||
            a.queuedCount != b.queuedCount || a.alertOpened != b.alertOpened
        ) {
            return false
        }
        val alertA = a.alert
        val alertB = b.alert
        if (alertA !== alertB &&
            (alertA?.id != alertB?.id || alertA?.sourceId != alertB?.sourceId || alertA?.durationMillis != alertB?.durationMillis)
        ) {
            return false
        }
        if (a.visibleIds != b.visibleIds || a.hiddenIds != b.hiddenIds) return false
        if (a.sourcesById.size != b.sourcesById.size) return false
        val left = a.sourcesById.values.iterator()
        val right = b.sourcesById.values.iterator()
        while (left.hasNext() && right.hasNext()) {
            val x = left.next()
            val y = right.next()
            if (x === y) continue
            if (x.id != y.id || x.kind != y.kind || x.lifecycle != y.lifecycle || x.priority != y.priority ||
                x.publisherId != y.publisherId || x.content.template != y.content.template ||
                x.content.actions.size != y.content.actions.size
            ) {
                return false
            }
        }
        return true
    }

    /** Reads what the status line says and remembers which state objects that took. */
    internal fun readHost(): HostState {
        val read = ArrayList<Any>(8)
        val state = Snapshot.observe(readObserver = { read += it }) {
            val settings = IslandSettingsStore.settings
            HostState(
                status = IslandOverlay.status,
                screenOn = IslandRuntime.screenOn,
                locked = IslandRuntime.deviceLocked,
                listener = IslandRuntime.listenerConnected,
                enabled = settings.enabled,
                layer = settings.layer,
            )
        }
        hostStates = read.toTypedArray()
        return state
    }

    internal fun onHost() {
        // Most settings changes arrive here and change none of this: no line, and no string either.
        val state = readHost()
        if (state == lastHostState) return
        lastHostState = state
        val status = state.status
        val text = "showing=${status.showing} reason=\"${status.reason}\" geometry=\"${status.geometry}\" " +
            "screenOn=${state.screenOn} locked=${state.locked} " +
            "listener=${state.listener} enabled=${state.enabled} layer=${state.layer}"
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
        val copy = this@IslandLog.lines()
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
