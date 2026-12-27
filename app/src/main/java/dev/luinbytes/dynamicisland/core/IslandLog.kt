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
 * A rolling record of what the Island decided and why, kept in memory only, for the debug report
 * buttons on the Setup screen.
 *
 * It is deliberately chatty about state (which activity, which presentation, why the overlay is
 * or is not showing) and silent about content: titles, message text, names and artwork never go
 * in. Sources are identified by ID, kind and publishing package only, and a notification by a
 * short hash of its key ([keyHash], [ref]). Nothing is written to disk and nothing leaves the
 * phone unless the user shares the report ([ReportUpload]) or pastes it somewhere.
 *
 * A "shows" line says what the Island is drawing each time that changes: which activity or pop
 * up, from which app, in which layout, which parts are filled in, which buttons by their
 * drawing, and whether the lock screen hid the words ([shown]). Read it next to the "status"
 * line, which says whether the window is up to draw it at all.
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

    /** What the last "shows" line said, as values. */
    private var lastShown: Shown? = null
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
        lastShown = null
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
        // in what is showing is worth a line, and only then is the line put together. The
        // "shows" line is weighed the same way, as values, before any of it is written out.
        val previous = lastEngine
        lastEngine = snapshot
        if (previous == null || !sameForLog(previous, snapshot)) {
            log("engine", "v${snapshot.version} ${describe(snapshot, counters = false)}")
        }
        checkShown(snapshot, lastHostState?.locked ?: false)
    }

    // region What is on the Island

    /**
     * What one piece of content looks like as drawn: which layout, which parts are filled in and
     * which buttons it has, by their built-in drawing. Never a word of it. Values that move on
     * their own, such as how far along a bar is or how long a timer has left, are left out, so
     * a running download or a ticking timer does not write a line a second.
     */
    internal data class Shape(
        val template: IslandTemplate,
        val by: String?,
        val icon: String,
        val title: Boolean,
        val text: Boolean,
        val appName: Boolean,
        val accessory: String,
        val progress: String,
        val picture: Boolean,
        val buttons: List<String>,
        val details: List<String>,
        val output: Boolean,
        val level: Boolean,
        val reply: Boolean,
        val canOpen: Boolean,
        val sensitive: Boolean,
        val redacted: Boolean,
        /** The rows of the unread stack, each as the shape of its face. Never a name or a word. */
        val unread: List<String> = emptyList(),
    ) {
        override fun toString(): String = buildString {
            append("template=").append(template)
            if (by != null) append(" by=").append(by)
            append(" icon=").append(icon)
            append(" title=").append(yes(title))
            append(" text=").append(yes(text))
            append(" appName=").append(yes(appName))
            append(" accessory=").append(accessory)
            append(" progress=").append(progress)
            append(" picture=").append(yes(picture))
            append(" buttons=").append(buttons)
            if (details.isNotEmpty()) append(" details=").append(details)
            if (output) append(" output=yes")
            if (level) append(" level=yes")
            if (reply) append(" reply=yes")
            append(" opens=").append(yes(canOpen))
            append(" private=").append(yes(sensitive))
            append(" lockRedacted=").append(yes(redacted))
            if (unread.isNotEmpty()) append(" unread=").append(unread)
        }
    }

    /** Everything the "shows" line says, as values that are cheap to compare. */
    internal data class Shown(
        val presentation: IslandPresentation,
        val id: String?,
        val kind: IslandSourceKind?,
        val publisher: String?,
        val opened: Boolean,
        /** True while the reply field stands where the pop up's buttons were. */
        val replyField: Boolean,
        val main: Shape?,
        val bubbles: List<String>,
        /** The unread stack riding on the far side of the pill, as its ID and how many rows it has. */
        val unreadBeside: String? = null,
    ) {
        override fun toString(): String = buildString {
            append(presentation)
            if (presentation == IslandPresentation.IDLE) {
                append(" nothing")
                return@buildString
            }
            append(' ').append(ref(id))
            if (kind != null) append(" kind=").append(kind)
            if (publisher != null) append(" from=").append(publisher)
            if (presentation == IslandPresentation.ALERT) append(" pulledOpen=").append(yes(opened))
            if (replyField) append(" replyField=open")
            if (main != null) append(' ').append(main) else append(" content=missing")
            if (bubbles.isNotEmpty()) append(" bubbles=").append(bubbles)
            if (unreadBeside != null) append(" unreadBeside=").append(unreadBeside)
        }
    }

    private fun yes(value: Boolean) = if (value) "yes" else "no"

    /** The package an icon names, which is all an alert says about who sent it. */
    private fun packageOf(icon: IslandIcon?): String? = when (icon) {
        is IslandIcon.Platform -> icon.packageName
        is IslandIcon.App -> icon.packageName
        else -> null
    }

    private fun iconShape(icon: IslandIcon?): String = when (icon) {
        null -> "none"
        is IslandIcon.Glyph -> "glyph:${icon.glyph}"
        is IslandIcon.Image -> if (icon.circular) "photo" else "image"
        is IslandIcon.Platform -> "app-small-icon"
        is IslandIcon.App -> "app-launcher-icon"
    }

    private fun accessoryShape(accessory: IslandAccessory): String = when (accessory) {
        IslandAccessory.None -> "none"
        is IslandAccessory.Label -> "label"
        is IslandAccessory.Countdown -> "countdown"
        is IslandAccessory.Stopwatch -> "stopwatch"
        is IslandAccessory.Frozen -> "frozen-time"
        is IslandAccessory.Ring -> if (accessory.label != null) "ring-with-words" else "ring"
        is IslandAccessory.Waveform -> if (accessory.animating) "waveform-moving" else "waveform-still"
        is IslandAccessory.Glyph -> "glyph:${accessory.glyph}"
        is IslandAccessory.Battery -> if (accessory.low) "battery-low" else "battery"
    }

    private fun progressShape(progress: IslandProgress?): String = when (progress) {
        null -> "none"
        IslandProgress.Indeterminate -> "indeterminate"
        is IslandProgress.Fraction -> "bar"
        is IslandProgress.Playback -> if (progress.seekable) "playback-seekable" else "playback"
        is IslandProgress.Timed -> "countdown"
    }

    /** A button as it may be logged: its drawing, never its label, and how it is set. */
    private fun buttonShape(action: IslandAction): String = buildString {
        append(action.glyph?.name ?: if (action.icon != null) "app-icon" else "text")
        if (action.role != IslandActionRole.NORMAL) append('/').append(action.role.name.lowercase(Locale.US))
        if (!action.enabled) append("/off")
        if (action.needsUnlock) append("/unlock")
    }

    private fun detailParts(details: IslandDetails?): List<String> {
        if (details == null) return emptyList()
        val parts = ArrayList<String>(6)
        if (details.appIcon != null) parts += "appIcon"
        if (!details.headerText.isNullOrBlank()) parts += "header"
        if (!details.longText.isNullOrBlank()) parts += "longText"
        if (details.largeIcon != null) parts += "largeIcon"
        if (details.chronometer != null) parts += if (details.chronometer.countsDown) "clock-down" else "clock-up"
        if (details.segmentedProgress != null) parts += "segmentedBar"
        if (details.postedAtMillis != null) parts += "postedAt"
        return parts
    }

    /** The shape of [content] as it would be drawn now, after the lock screen took its share. */
    internal fun shape(content: IslandContent, locked: Boolean, by: String? = null): Shape {
        val drawn = content.forDisplay(locked)
        return Shape(
            template = drawn.template,
            by = by,
            icon = iconShape(drawn.icon),
            title = drawn.title.isNotBlank(),
            text = !drawn.subtitle.isNullOrBlank(),
            appName = !drawn.appLabel.isNullOrBlank(),
            accessory = accessoryShape(drawn.accessory),
            progress = progressShape(drawn.progress),
            picture = drawn.artwork != null,
            buttons = drawn.actions.map(::buttonShape),
            details = detailParts(drawn.details),
            output = drawn.output != null,
            level = drawn.level != null,
            reply = drawn.reply != null,
            canOpen = drawn.canOpen,
            sensitive = content.sensitive,
            redacted = locked && content.sensitive,
            unread = drawn.unread.map { row -> iconShape(row.content.icon) + if (locked && row.content.sensitive) " lockRedacted" else "" },
        )
    }

    /** What [snapshot] puts on the Island on a phone that is [locked] or not. */
    internal fun shown(snapshot: IslandSnapshot, locked: Boolean): Shown {
        val presentation = snapshot.presentation
        val alert = snapshot.alert
        if (presentation == IslandPresentation.ALERT && alert != null) {
            val content = snapshot.alertContent ?: alert.content
            val drawn = content.forDisplay(locked)
            // The same test the card plan makes: the field replaces the buttons.
            val replyField = snapshot.composing && !locked && snapshot.alertOpened && drawn.reply?.freeForm == true
            val shape = shape(content, locked)
            val owner = alert.sourceId?.let(snapshot.sourcesById::get)
            val publisher = owner?.publisherId
                ?: packageOf(content.icon)
                ?: packageOf(content.details?.appIcon)
            return Shown(
                presentation = presentation,
                id = alert.id,
                kind = owner?.kind,
                publisher = publisher,
                opened = snapshot.alertOpened,
                replyField = replyField,
                main = if (replyField) shape.copy(buttons = emptyList()) else shape,
                bubbles = emptyList(),
            )
        }
        val mainId = when (presentation) {
            IslandPresentation.EXPANDED -> snapshot.expandedSourceId ?: snapshot.selectedId
            IslandPresentation.IDLE -> null
            else -> snapshot.selectedId
        }
        val source = mainId?.let(snapshot.sourcesById::get)
        // Only the pill draws bubbles beside it. An open card covers them.
        val drawsBubbles = presentation == IslandPresentation.COMPACT || presentation == IslandPresentation.MULTIPLE
        val bubbles = if (!drawsBubbles) {
            emptyList()
        } else {
            snapshot.visibleIds.filter { it != mainId }.map { id ->
                val other = snapshot.sourcesById[id]
                if (other == null) {
                    "${ref(id)} missing"
                } else {
                    // As the bubble draws it: after the lock screen took its share.
                    val drawn = other.content.forDisplay(locked)
                    "${ref(id)} ${other.kind} ${other.content.template} icon=${iconShape(drawn.icon)} " +
                        "accessory=${accessoryShape(drawn.accessory)} lockRedacted=${yes(locked && other.content.sensitive)}"
                }
            }
        }
        return Shown(
            presentation = presentation,
            id = mainId,
            kind = source?.kind,
            publisher = source?.publisherId,
            opened = false,
            replyField = snapshot.composing && !locked,
            main = source?.let { shape(it.content, locked) },
            bubbles = bubbles,
            unreadBeside = snapshot.unreadId?.takeIf { drawsBubbles }?.let { id ->
                "${ref(id)} rows=${snapshot.sourcesById[id]?.content?.unread?.size ?: 0}"
            },
        )
    }

    /**
     * Writes a "shows" line when what the Island draws changed: another activity, another layout,
     * a part filled in or emptied, a button more or less, or the lock screen hiding the words.
     */
    internal fun checkShown(snapshot: IslandSnapshot, locked: Boolean) {
        val now = shown(snapshot, locked)
        if (now == lastShown) return
        lastShown = now
        log("shows", now.toString())
    }

    // endregion

    /**
     * True when [describe] without counters would say the same of both, found out by comparing
     * the fields it prints and not by printing them. Has to stay in step with [describe].
     */
    internal fun sameForLog(a: IslandSnapshot, b: IslandSnapshot): Boolean {
        if (a === b) return true
        if (a.presentation != b.presentation || a.selectedId != b.selectedId ||
            a.selectionOrigin != b.selectionOrigin || a.expandedSourceId != b.expandedSourceId ||
            a.queuedCount != b.queuedCount || a.alertOpened != b.alertOpened || a.unreadId != b.unreadId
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
        val lockChanged = lastHostState?.locked != state.locked
        lastHostState = state
        // Locking changes what a private card shows without the engine publishing anything.
        if (lockChanged && started) checkShown(IslandStateEngine.snapshot, state.locked)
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
            "queued=${snapshot.queuedCount} unreadBeside=${ref(snapshot.unreadId)} alert=${ref(alert?.id)} alertFor=${ref(alert?.sourceId)} " +
            "alertMs=${alert?.durationMillis ?: 0} alertOpened=${snapshot.alertOpened} sources=[$sources]"
    }

    /** Every setting, with the app and calendar lists reduced to how many are in them. */
    internal fun describe(settings: IslandSettings): String =
        settings.copy(blockedPackages = emptySet(), alwaysShowPackages = emptySet(), nextUpSkippedCalendars = emptySet()).toString()
            .replace("blockedPackages=[]", "blockedPackages=${settings.blockedPackages.size} apps")
            .replace("alwaysShowPackages=[]", "alwaysShowPackages=${settings.alwaysShowPackages.size} apps")
            .replace("nextUpSkippedCalendars=[]", "nextUpSkippedCalendars=${settings.nextUpSkippedCalendars.size} calendars")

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
            out.append(field.name).append(' ').append(shown(field.name, before)).append(" to ").append(shown(field.name, after))
        }
        return out.toString()
    }

    private fun shown(name: String, value: Any?): String = when {
        value !is Collection<*> -> value.toString()
        // Island's own names for its icons, nothing of the user's.
        name == "statusBarHiddenIcons" -> value.toString()
        name.endsWith("Calendars") -> "${value.size} calendars"
        else -> "${value.size} apps"
    }

    private fun device(): String =
        "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"

    /** Everything needed to see what went wrong, as plain text. Never contains notification text. */
    fun report(context: Context): String {
        val display = try {
            IslandOverlay.debugLines()
        } catch (error: RuntimeException) {
            listOf("unavailable: ${error.javaClass.simpleName}")
        }
        return buildReport(
            header = listOf(
                "Taken ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date())}, " +
                    "+${SystemClock.elapsedRealtime()}",
                "App ${versionName(context)}, ${device()}",
            ),
            now = lastHost,
            snapshot = IslandStateEngine.snapshot,
            settings = IslandSettingsStore.settings,
            display = display,
            diagnostics = IslandRuntime.diagnostics(),
        )
    }

    /** The installed version, or nothing when the phone will not say. */
    internal fun versionName(context: Context): String = try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
    } catch (_: Exception) {
        ""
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
