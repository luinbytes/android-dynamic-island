package dev.luinbytes.dynamicisland.core

import androidx.compose.runtime.mutableStateOf
import java.util.Collections

/**
 * Process-local source store and presentation arbiter.
 *
 * Adapters report facts here; the renderer animates between the immutable snapshots this object
 * publishes. Adapters never draw and the renderer never mutates sources.
 *
 * All mutations are confined to one thread (the main thread in the app). Source payloads are never
 * written to disk. Unavailable and terminal records have their content scrubbed immediately. A
 * terminal ID stays tombstoned so a delayed callback cannot revive it; a new activity needs a new
 * ID. Tombstones are bounded: the oldest are forgotten once [MAX_TOMBSTONES] is exceeded.
 */
object IslandStateEngine {
    const val POLICY_VERSION: String = "android-v4"
    const val MAX_VISIBLE_SOURCES: Int = 3
    private const val MAX_TOMBSTONES = 512
    private const val MAX_QUEUED_ALERTS = 4
    /** How [dev.luinbytes.dynamicisland.sources.NotificationSource] starts the ID of every source it publishes. */
    private const val NOTIFICATION_ID_PREFIX = "notif:"

    /** Replaced in unit tests, where there is no main looper. */
    @Volatile
    var threadGuard: () -> Unit = {
        check(android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            "IslandStateEngine mutations must run on the main thread"
        }
    }

    private val sourceRecords = LinkedHashMap<String, IslandSource>()
    private val terminalIds = LinkedHashSet<String>()
    /** Sources the user swiped away, with what they looked like then. See [setHidden]. */
    private val hiddenIds = LinkedHashMap<String, HiddenMark>()
    private val alertQueue = ArrayDeque<IslandAlert>()
    private var selectedSourceId: String? = null
    private var selectionOrigin = IslandSelectionOrigin.AUTOMATIC
    private var expandedSourceId: String? = null
    /** The pop up the user pulled open. See [openAlert]. */
    private var openedAlertId: String? = null

    /** The pop up whose reply field is open. See [beginReply]. */
    private var composingAlertId: String? = null

    /** The row of the notifications card whose reply field is open. Never set together with [composingAlertId]. */
    private var composingNoteId: String? = null

    /** True while a reply field is open. See [beginReply]. */
    val isComposing: Boolean get() = composingAlertId != null || composingNoteId != null

    /** Sources below this priority are kept out of the Island for now. See [setFloor]. */
    private var floor = 0
    /** Sources kept out of the Island by ID for now. See [setWithheld]. */
    private var withheld: Set<String> = emptySet()
    /** What the user had chosen when the display filter took it away, to give it back afterwards. */
    private var parkedSelectionId: String? = null
    /** What the last "groups" log line said, so it is written only when the grouping changes. */
    private var loggedGroups = ""

    /** Buttons that were pressed and wait for the other app, by [pendingKey]. See [markPending]. */
    private val pendingMarks = LinkedHashMap<String, PendingMark>()

    /** True while a finger is down on the Island. See [setHeld]. */
    private var held = false

    /** True while a finger is down on the Island. See [setHeld]. */
    val isHeld: Boolean get() = held

    /** The pop up that was showing when the finger landed, or null when there was none. */
    private var heldAlertId: String? = null

    /** The pull down glance its owner keeps ready. Never one of [sourceRecords]. See [setGlance]. */
    private var glance: IslandSource? = null

    /** True while the glance is pulled open. See [setExpanded]. */
    private var glanceOpen = false

    /** True inside [besideActivity]. */
    private var openingBeside = false

    /** The activities that were there when a card was opened beside them. They do not close it; a new one does. */
    private var beside: Set<String> = emptySet()

    /** The notifications card while it is open. Never one of [sourceRecords]. See [setNotifications]. */
    private var notifications: IslandSource? = null

    private val observableSnapshot = mutableStateOf(emptySnapshot(0L))
    private val listeners = LinkedHashSet<(IslandSnapshot) -> Unit>()

    /** Calls [listener] after every published snapshot. Returns a handle that removes it. */
    fun addListener(listener: (IslandSnapshot) -> Unit): () -> Unit {
        listeners += listener
        return { listeners -= listener }
    }

    /** Compose reads this as observable state and receives one complete snapshot per change. */
    val snapshot: IslandSnapshot
        get() = observableSnapshot.value

    /** Adds or updates one source if its per-source revision is newer. */
    fun upsert(source: IslandSource): Boolean {
        threadGuard()
        validate(source)

        if (source.id in terminalIds) return refused("upsert", source.id, "already ended")
        val previous = sourceRecords[source.id]
        if (previous != null) {
            if (source.revision <= previous.revision) {
                return refused("upsert", source.id, "revision ${source.revision} is not newer than ${previous.revision}")
            }
            // An ID cannot silently change owners mid-lifecycle.
            if (source.publisherId != previous.publisherId) return refused("upsert", source.id, "publisher changed")
        }
        if (previous == null) {
            IslandLog.log("engine", "new source ${IslandLog.ref(source.id)} kind=${source.kind} by=${source.publisherId}")
        }

        if (source.lifecycle.isTerminal()) {
            return terminalize(source.id, source.revision, source.lifecycle)
        }

        val stored = source.scrubIfUnavailable()
        sourceRecords[source.id] = stored
        reviewHidden(source)
        reviewPending(stored)
        publish()
        return true
    }

    /**
     * Changes only lifecycle for a known source. Reconnecting an unavailable source requires a
     * fresh [upsert] so stale or permission-revoked content is never re-exposed.
     */
    fun transition(id: String, revision: Long, lifecycle: IslandLifecycle): Boolean {
        threadGuard()
        require(id.isNotBlank()) { "Source ID must not be blank" }
        require(revision >= 0L) { "Source revision must be non-negative" }

        if (id in terminalIds) return refused("transition", id, "already ended")
        val previous = sourceRecords[id] ?: return if (lifecycle.isTerminal()) {
            terminalize(id, revision, lifecycle)
        } else {
            refused("transition", id, "unknown source")
        }
        if (revision <= previous.revision) {
            return refused("transition", id, "revision $revision is not newer than ${previous.revision}")
        }
        if (previous.lifecycle == IslandLifecycle.UNAVAILABLE && !lifecycle.isTerminal()) {
            return refused("transition", id, "unavailable sources need a fresh upsert")
        }
        IslandLog.log("engine", "transition ${IslandLog.ref(id)} ${previous.lifecycle} to $lifecycle")

        if (lifecycle.isTerminal()) return terminalize(id, revision, lifecycle)

        val stored = previous.copy(lifecycle = lifecycle, revision = revision).scrubIfUnavailable()
        sourceRecords[id] = stored
        reviewPending(stored)
        publish()
        return true
    }

    /** Terminally removes a source. The tombstone also covers an end arriving before its start. */
    fun remove(id: String, revision: Long): Boolean = transition(id, revision, IslandLifecycle.ENDED)

    /**
     * Ends a source and drops its record and tombstone, so the same ID can be published again.
     * Only for owners whose callbacks are synchronous and cannot arrive late.
     */
    fun discard(id: String): Boolean {
        threadGuard()
        val known = sourceRecords.remove(id) != null
        val tombstoned = terminalIds.remove(id)
        hiddenIds.remove(id)
        dropPending(id, "the activity is gone")
        // An alert that opens this activity must not outlive it, or its tap would lead nowhere.
        val alerted = alertQueue.removeAll { it.sourceId == id }
        if (!known && !tombstoned && !alerted) return false
        IslandLog.log("engine", "discard ${IslandLog.ref(id)} known=$known tombstoned=$tombstoned alerts=$alerted")
        publish()
        return true
    }

    /**
     * Selects a currently eligible source manually, or restores automatic selection with null.
     * An open card closes when the selection moves, unless [keepExpanded], in which case the
     * newly selected source takes the card over in the same step.
     */
    fun select(id: String?, keepExpanded: Boolean = false): Boolean {
        threadGuard()
        val eligibleIds = orderedEligibleSources().map { it.id }
        if (id != null && id !in eligibleIds) return false

        val newId = id ?: eligibleIds.firstOrNull()
        val newOrigin = if (id == null) IslandSelectionOrigin.AUTOMATIC else IslandSelectionOrigin.USER
        if (selectedSourceId == newId && selectionOrigin == newOrigin) return false

        IslandLog.log(
            "engine",
            "select ${IslandLog.ref(newId)} origin=$newOrigin was=${IslandLog.ref(selectedSourceId)} keepExpanded=$keepExpanded",
        )
        selectedSourceId = newId
        selectionOrigin = newOrigin
        // A new choice replaces the one the display filter was keeping for later.
        parkedSelectionId = null
        if (expandedSourceId != selectedSourceId) {
            expandedSourceId = if (keepExpanded && expandedSourceId != null) selectedSourceId else null
        }
        publish()
        return true
    }

    /**
     * Moves the selection to the next (+1) or previous (-1) eligible source, wrapping around.
     * With [keepExpanded] an open card stays open and shows the source that was switched to.
     */
    fun cycle(direction: Int, keepExpanded: Boolean = false): Boolean {
        threadGuard()
        val eligibleIds = orderedEligibleSources().map { it.id }
        if (eligibleIds.size < 2) return false
        val index = eligibleIds.indexOf(selectedSourceId).coerceAtLeast(0)
        val next = eligibleIds[Math.floorMod(index + direction, eligibleIds.size)]
        return select(next, keepExpanded)
    }

    /**
     * Expands or collapses the selected visible source, keeping expansion bound to its ID.
     * Opening lets go of the pop ups of that source and of every one that is not
     * [IslandAlert.urgent]; an urgent one of another source stays in the queue.
     */
    fun setExpanded(sourceId: String, expanded: Boolean): Boolean {
        threadGuard()
        require(sourceId.isNotBlank()) { "Source ID must not be blank" }
        if (sourceId == glance?.id) return setGlanceOpen(expanded)
        if (sourceId != selectedSourceId || sourceId !in snapshot.visibleIds) return false

        val nextExpandedId = if (expanded) sourceId else null
        if (expandedSourceId == nextExpandedId) return false
        expandedSourceId = nextExpandedId
        IslandLog.log(
            "engine",
            "expanded=$expanded ${IslandLog.ref(sourceId)}" +
                if (expanded && alertQueue.isNotEmpty()) " letting go of its own and the ordinary pop ups of ${alertQueue.size}" else "",
        )
        // The card answers its own pop ups and ordinary news is let go. A ringing alarm or a
        // call of another activity is neither: it stays, covers the card and gives it back.
        if (expanded) alertQueue.removeAll { it.sourceId == sourceId || !it.urgent }
        publish()
        return true
    }

    /** Collapses whatever is expanded, the glance and the notifications too. */
    fun collapse(): Boolean {
        threadGuard()
        if (glanceOpen) return setGlanceOpen(false)
        if (notifications != null) return setNotifications(null)
        if (expandedSourceId == null) return false
        IslandLog.log("engine", "collapse ${IslandLog.ref(expandedSourceId)}")
        expandedSourceId = null
        publish()
        return true
    }

    /**
     * The pull down glance: what the resting Island opens to when it is pulled down, or held,
     * and nothing is live. Null when there is none, and the glance closes if it was open. Its
     * owner calls this again whenever what the glance says changes; nothing is published when
     * it is the same as before.
     *
     * The glance is not an activity. It takes no place in the pill or the bubbles, is never
     * selected, hidden or counted, and shows only as the card it is pulled open to, with
     * [setExpanded] on its ID. It opens only while nothing else is on the Island: no activity,
     * no pop up, nothing hidden by the user (a pull brings that back instead), and no priority
     * floor. It closes by itself the moment one of those arrives, unless a finger is on it, and
     * with [collapse] like any card.
     */
    fun setGlance(source: IslandSource?): Boolean {
        threadGuard()
        if (source != null) validate(source)
        if (source == glance) return false
        if ((source == null) != (glance == null)) {
            IslandLog.log("engine", if (source == null) "glance gone open=$glanceOpen" else "glance ready ${IslandLog.ref(source.id)}")
        }
        glance = source
        publish()
        return true
    }

    /** The glance as its owner last handed it over, whether or not it may show now. See [setGlance]. */
    val readyGlance: IslandGlance? get() = glance?.content?.glance

    /**
     * Why the glance may not be open now, or null when it may: no activity takes a place or
     * waits hidden by the user, and no floor is up. A pop up is left to [publish], which may
     * keep it waiting under a finger.
     */
    private fun glanceBlocker(): String? = when {
        glance == null -> "there is no glance"
        floor > 0 -> "the floor is up"
        sourceRecords.values.any { it.lifecycle.isEligible() && (it.id in hiddenIds || it.id !in withheld) } ->
            "an activity is on the Island or hidden"
        else -> null
    }

    private fun setGlanceOpen(open: Boolean): Boolean {
        if (open == glanceOpen) return false
        if (open) {
            val blocker = if (mayOpenBeside()) null else {
                glanceBlocker() ?: "a pop up is showing".takeIf { snapshot.presentation != IslandPresentation.IDLE }
            }
            if (blocker != null) return refused("glance", glance?.id ?: "none", blocker)
        }
        glanceOpen = open
        IslandLog.log("engine", "glance open=$open")
        publish()
        return true
    }

    /**
     * The card with the phone's notifications. Like the glance it is not an activity: no place in
     * the pill, never selected, hidden or counted. Unlike the glance nothing is kept ready, so
     * there is a source only while the card is open: a first [source] opens it, another redraws
     * it, null closes it. It opens from the resting Island or [besideActivity], and closes by
     * itself when a new activity takes the Island or the floor goes up. A pop up only covers it.
     */
    fun setNotifications(source: IslandSource?): Boolean {
        threadGuard()
        if (source != null) validate(source)
        if (source == notifications) return false
        if ((source == null) != (notifications == null)) {
            if (source != null && (floor > 0 || snapshot.presentation != IslandPresentation.IDLE) && !mayOpenBeside()) {
                return refused("notifications", source.id, "the Island is not at rest")
            }
            IslandLog.log("engine", "notifications open=${source != null}")
        }
        notifications = source
        publish()
        return true
    }

    /**
     * Lets [open] open the glance or the notifications although an activity has the pill, as a
     * tap on the clock or the battery beside that pill does. The activity stays where it is and
     * its pill is back when the card closes.
     */
    fun besideActivity(open: () -> Boolean): Boolean {
        threadGuard()
        openingBeside = true
        return try {
            open()
        } finally {
            openingBeside = false
        }
    }

    /** Also notes which activities those are. Nothing covers a card, a pop up or another app's fullscreen. */
    private fun mayOpenBeside(): Boolean {
        val pill = snapshot.presentation == IslandPresentation.COMPACT || snapshot.presentation == IslandPresentation.MULTIPLE
        if (!openingBeside || floor > 0 || !pill) return false
        beside = orderedEligibleSources().mapTo(HashSet()) { it.id }
        return true
    }

    /** True from the moment the notifications card opens until it closes, under a pop up too. */
    val notificationsOpen: Boolean get() = notifications != null

    /**
     * Hides a source from the Island without ending it. The publisher's work continues. This is a
     * soft dismiss: the source comes back by itself as soon as it meaningfully changes (see
     * [HiddenMark]), when the user restores it, or when [restoreHidden] runs because the screen
     * went off and on again.
     */
    fun setHidden(sourceId: String, hidden: Boolean): Boolean {
        threadGuard()
        val source = sourceRecords[sourceId] ?: return false
        val changed = if (hidden) {
            if (sourceId in hiddenIds) false else {
                hiddenIds[sourceId] = HiddenMark.of(source)
                true
            }
        } else {
            hiddenIds.remove(sourceId) != null
        }
        if (!changed) return false
        IslandLog.log(
            "engine",
            (if (hidden) "soft dismiss " else "restore ") + IslandLog.ref(sourceId) +
                " kind=${source.kind} prio=${source.priority} hiddenNow=${hiddenIds.size}",
        )
        publish()
        return true
    }

    /** Restores every source the user has hidden. */
    fun restoreHidden(): Boolean {
        threadGuard()
        if (hiddenIds.isEmpty()) return false
        IslandLog.log("engine", "restore all hidden count=${hiddenIds.size}")
        hiddenIds.clear()
        publish()
        return true
    }

    val hiddenSourceIds: Set<String> get() = hiddenIds.keys.toSet()

    /**
     * The display filter, part one: only sources with at least [minPriority] may show, and only
     * [IslandAlert.urgent] pop ups, until the floor is lowered again. Zero lets everything show.
     *
     * Nothing is lost while the floor is up. Filtered sources stay in the snapshot's
     * `sourcesById`, keep their hidden marks and are not reported as hidden by the user. A
     * choice the user made that the floor takes away is remembered and given back when it may
     * show again. Pop ups that are not urgent are let go, the ones waiting and the one showing:
     * Android still shows its own banner over a fullscreen app, and the notification stays in
     * the shade.
     *
     * Publishes a snapshot when the value changes, so a snapshot listener must not call this
     * from inside its own callback with a value that depends on the snapshot it was handed.
     */
    fun setFloor(minPriority: Int): Boolean {
        threadGuard()
        val next = minPriority.coerceAtLeast(0)
        if (next == floor) return false
        val raised = next > floor
        IslandLog.log("engine", "floor $floor to $next")
        floor = next
        if (raised) {
            val before = alertQueue.size
            if (alertQueue.removeAll { !it.urgent }) {
                IslandLog.log("alert", "dismissed ${before - alertQueue.size} below the floor, left=${alertQueue.size}")
            }
        }
        publish()
        return true
    }

    /** The priority floor in force. See [setFloor]. */
    val priorityFloor: Int get() = floor

    /**
     * The display filter, part two: the sources with these IDs stay out of the Island until the
     * set changes, on the same terms as [setFloor]. An ID that names no source is harmless.
     */
    fun setWithheld(ids: Set<String>): Boolean {
        threadGuard()
        if (ids == withheld) return false
        withheld = ids.toSet()
        IslandLog.log("engine", "withheld ${withheld.map { IslandLog.ref(it) }}")
        publish()
        return true
    }

    /** The IDs kept out by [setWithheld]. */
    val withheldIds: Set<String> get() = withheld

    /**
     * A button was pressed and the press went to another app. Until that app answers, the button
     * is named in [IslandSnapshot.pendingActions], so the renderer can dim it and a second press
     * can be refused. The source's content is not touched: its owner and the hidden marks compare
     * content, and a decorated copy would be taken for a change by the app.
     *
     * The mark goes by itself when the app answers by changing the labels or the set of its
     * buttons, and when the source ends. A plain update, such as a download moving on, leaves it:
     * that is not an answer. An answer that arrives before [releasePending] is kept until then,
     * so the button that takes the pressed one's place cannot be hit by the second half of a
     * double tap. Whoever marks also has to call [releasePending] a moment later and
     * [clearPending] after a while, because an app may never answer; the engine keeps no clock.
     *
     * Returns false when the source or the button is not there, the button is switched off, or
     * it is marked already.
     */
    fun markPending(sourceId: String, actionId: String): Boolean {
        threadGuard()
        val source = sourceRecords[sourceId] ?: return false
        if (source.content.actions.none { it.id == actionId && it.enabled }) return false
        val key = pendingKey(sourceId, actionId)
        if (key in pendingMarks) return false
        pendingMarks[key] = PendingMark(sourceId, buttonSignature(source))
        IslandLog.log("engine", "button $actionId on ${IslandLog.ref(sourceId)} waits for its app, waiting=${pendingMarks.size}")
        publish()
        return true
    }

    /**
     * The shortest time a pressed button stays dimmed is over. A mark whose app has answered
     * meanwhile goes now; one still waiting stays until the answer or [clearPending].
     */
    fun releasePending(sourceId: String, actionId: String): Boolean {
        threadGuard()
        val key = pendingKey(sourceId, actionId)
        val mark = pendingMarks[key] ?: return false
        mark.settling = false
        if (!mark.answered) return false
        pendingMarks.remove(key)
        IslandLog.log("engine", "button $actionId on ${IslandLog.ref(sourceId)} free again: its app had answered")
        publish()
        return true
    }

    /**
     * True for the moment after the app answered a press by changing the buttons of [sourceId],
     * until [releasePending]. What sits under the finger now is not what was pressed, so the
     * second half of a double tap must not land on it: Answer must not become Hang up.
     */
    fun buttonsJustChanged(sourceId: String): Boolean {
        if (pendingMarks.isEmpty()) return false
        return pendingMarks.values.any { it.sourceId == sourceId && it.answered }
    }

    /** Stops waiting for one pressed button, answered or not. */
    fun clearPending(sourceId: String, actionId: String): Boolean {
        threadGuard()
        if (pendingMarks.remove(pendingKey(sourceId, actionId)) == null) return false
        IslandLog.log("engine", "button $actionId on ${IslandLog.ref(sourceId)} free again: stopped waiting")
        publish()
        return true
    }

    /** Stops waiting for every pressed button. */
    fun clearPending(): Boolean {
        threadGuard()
        if (pendingMarks.isEmpty()) return false
        IslandLog.log("engine", "stopped waiting for ${pendingMarks.size} pressed buttons")
        pendingMarks.clear()
        publish()
        return true
    }

    /** Every alert that has not gone yet: the one showing first, then the ones waiting their turn. */
    val alerts: List<IslandAlert> get() = alertQueue.toList()

    /**
     * Shows a momentary banner. An alert with the same ID as the current or a queued one replaces
     * it in place. An [IslandAlert.urgent] one goes in front of the ordinary ones, also the one
     * showing, which then waits. The oldest ordinary queued alerts are dropped once the queue
     * is full.
     *
     * An open card stays expanded underneath: the banner takes over the presentation, and the
     * card is back as soon as the last alert has gone.
     *
     * While a priority floor is up ([setFloor]) only an [IslandAlert.urgent] alert is taken.
     * Returns false for one that was let go.
     */
    fun postAlert(alert: IslandAlert): Boolean {
        threadGuard()
        require(alert.id.isNotBlank()) { "Alert ID must not be blank" }
        require(alert.durationMillis > 0L) { "Alert duration must be positive" }
        if (floor > 0 && !alert.urgent) {
            IslandLog.log("alert", "not shown ${IslandLog.ref(alert.id)} for=${IslandLog.ref(alert.sourceId)}: below the floor $floor")
            return false
        }
        val index = alertQueue.indexOfFirst { it.id == alert.id }
        if (index >= 0) {
            alertQueue[index] = alert
            IslandLog.log("alert", "replaced ${IslandLog.ref(alert.id)} at=$index of ${alertQueue.size} ms=${alert.durationMillis}")
        } else {
            // Something urgent does not wait its turn behind ordinary news. A call goes in front
            // of everything that is not a call: a ringing alarm would hold the Answer button back
            // for as long as it rings, and is back the moment the call's pop up has gone. An
            // alarm goes in front of every ordinary pop up, the one showing included. Under a
            // finger the one that is held stays on screen all the same, see [publish].
            val ahead = when {
                !alert.urgent -> -1
                alert.untilDismissed -> alertQueue.indexOfFirst { !it.urgent }
                else -> alertQueue.indexOfFirst { !it.urgent || it.untilDismissed }
            }
            if (alert.urgent && isComposing) {
                // Nothing waits behind a reply field for up to a minute when it matters this
                // much: a call or an alarm takes the Island, and the field closes under it.
                IslandLog.log("alert", "reply field on ${IslandLog.ref(composingAlertId ?: composingNoteId)} closed: an urgent pop up arrived")
                composingAlertId = null
                composingNoteId = null
            }
            if (ahead >= 0) {
                if (ahead == 0 && !held) IslandLog.log("alert", "${IslandLog.ref(alertQueue.first().id)} gives way to an urgent pop up and waits")
                alertQueue.add(ahead, alert)
            } else {
                alertQueue.addLast(alert)
            }
            IslandLog.log(
                "alert",
                "queued ${IslandLog.ref(alert.id)} for=${IslandLog.ref(alert.sourceId)} ms=${alert.durationMillis} " +
                    "haptic=${alert.haptic} detail=${alert.detail != null} position=${alertQueue.indexOf(alert)} held=$held",
            )
            while (alertQueue.size > MAX_QUEUED_ALERTS + 1) {
                // The oldest ordinary one waiting goes: never the one just posted or the one
                // showing, and a call or something that stays until it is dealt with only when
                // nothing else is left to drop.
                val shown = snapshot.alert?.id
                fun oldest(rule: (IslandAlert) -> Boolean) =
                    alertQueue.indexOfFirst { it !== alert && it.id != shown && rule(it) }.takeIf { it >= 0 }
                val index = oldest { !it.urgent && !it.untilDismissed }
                    ?: oldest { !it.urgent }
                    ?: oldest { !it.untilDismissed }
                    ?: oldest { true }
                    ?: alertQueue.indexOfFirst { it !== alert }
                val dropped = alertQueue.removeAt(index)
                IslandLog.log("alert", "dropped ${IslandLog.ref(dropped.id)}: queue full")
            }
        }
        publish()
        return true
    }

    /**
     * Opens the pop up that is showing to its [IslandAlert.detail]. It stays the same pop up, in
     * the same place in the queue; only what it shows grows. Under a finger one that waits opens
     * too: it is what that finger's press on a card asked for.
     */
    fun openAlert(id: String): Boolean {
        threadGuard()
        val asked = (if (held) alertQueue.firstOrNull { it.id == id } else snapshot.alert) ?: return false
        if (asked.id != id || asked.detail == null || openedAlertId == id) return false
        if (held) heldAlertId = id
        openedAlertId = id
        IslandLog.log("alert", "opened ${IslandLog.ref(id)} to its detail")
        publish()
        return true
    }

    /**
     * Opens the reply field of the pop up that is showing, or of the notification expanded on its
     * card. Only for a pop up the user pulled open, and only where its app takes typed text
     * ([IslandReply.freeForm]).
     *
     * While the field is open what it is on stays on screen: a newer pop up waits in the queue, as
     * it does under a finger, and a new activity does not close the card, so nothing takes the
     * field away in the middle of a word. The one exception is an [IslandAlert.urgent] pop up, see
     * [postAlert]. The field closes by itself as soon as its pop up goes, its row is folded, or its
     * app no longer takes typed text. The engine never sees what is typed.
     */
    fun beginReply(): Boolean {
        threadGuard()
        snapshot.openNote?.let { note ->
            if (note.content.reply?.freeForm != true || composingNoteId == note.id) return false
            composingNoteId = note.id
            IslandLog.log("engine", "reply field opened on ${note.id}")
            publish()
            return true
        }
        val shown = snapshot.alert ?: return false
        if (!snapshot.alertOpened || shown.detail?.reply?.freeForm != true) return false
        if (composingAlertId == shown.id) return false
        composingAlertId = shown.id
        IslandLog.log("alert", "reply field opened on ${IslandLog.ref(shown.id)}")
        publish()
        return true
    }

    /** Closes the reply field. What it was on stays open. Returns false when none was open. */
    fun endReply(): Boolean {
        threadGuard()
        val id = composingAlertId ?: composingNoteId ?: return false
        composingAlertId = null
        composingNoteId = null
        IslandLog.log("alert", "reply field closed on ${IslandLog.ref(id)}")
        publish()
        return true
    }

    /**
     * A finger is down on the Island ([held] true) or the last one has lifted. While it is down
     * nothing is swapped under it: the activity in the pill stays the one that was there, even
     * when a more urgent one starts, and a new pop up waits in the queue instead of taking over.
     * Updates to what is already showing still arrive, and so does its end. Everything that
     * waited takes its place the moment the finger lifts.
     */
    fun setHeld(held: Boolean): Boolean {
        threadGuard()
        if (this.held == held) return false
        this.held = held
        heldAlertId = if (held) snapshot.alert?.id else null
        IslandLog.log("engine", "held=$held alert=${IslandLog.ref(heldAlertId)} waiting=${alertQueue.size}")
        // Landing changes nothing by itself; lifting lets whatever waited through.
        if (!held) publish()
        return true
    }

    /** Ends the alert with this ID, whether it is showing or still queued. */
    fun dismissAlert(id: String): Boolean {
        threadGuard()
        if (!alertQueue.removeAll { it.id == id }) return false
        IslandLog.log("alert", "dismissed ${IslandLog.ref(id)} left=${alertQueue.size}")
        publish()
        return true
    }

    /** Ends every alert tied to a source, for example when its notification is removed. */
    fun dismissAlertsFor(sourceId: String): Boolean {
        threadGuard()
        if (!alertQueue.removeAll { it.sourceId == sourceId }) return false
        IslandLog.log("alert", "dismissed all for ${IslandLog.ref(sourceId)} left=${alertQueue.size}")
        publish()
        return true
    }

    /** Ends every alert that [predicate] picks out, showing or queued. */
    fun dismissAlerts(predicate: (IslandAlert) -> Boolean): Boolean {
        threadGuard()
        val before = alertQueue.size
        if (!alertQueue.removeAll(predicate)) return false
        IslandLog.log("alert", "dismissed ${before - alertQueue.size} by rule, left=${alertQueue.size}")
        publish()
        return true
    }

    fun clearAlerts(): Boolean {
        threadGuard()
        if (alertQueue.isEmpty()) return false
        IslandLog.log("alert", "cleared ${alertQueue.size}")
        alertQueue.clear()
        publish()
        return true
    }

    /** Drops everything. For tests and for a full stop of the app's sources. */
    fun reset() {
        threadGuard()
        sourceRecords.clear()
        terminalIds.clear()
        hiddenIds.clear()
        alertQueue.clear()
        selectedSourceId = null
        selectionOrigin = IslandSelectionOrigin.AUTOMATIC
        expandedSourceId = null
        openedAlertId = null
        composingAlertId = null
        composingNoteId = null
        held = false
        heldAlertId = null
        glance = null
        glanceOpen = false
        notifications = null
        beside = emptySet()
        floor = 0
        withheld = emptySet()
        parkedSelectionId = null
        loggedGroups = ""
        pendingMarks.clear()
        publish()
    }

    private fun terminalize(id: String, revision: Long, lifecycle: IslandLifecycle): Boolean {
        val previous = sourceRecords[id]
        if (id in terminalIds) return false
        if (previous != null && revision <= previous.revision) return false

        IslandLog.log("engine", "ended ${IslandLog.ref(id)} as $lifecycle known=${previous != null}")
        terminalIds += id
        hiddenIds -= id
        dropPending(id, "the activity ended")
        alertQueue.removeAll { it.sourceId == id }
        // Terminal records carry no content, so only the tombstone needs to be kept.
        sourceRecords.remove(id)
        while (terminalIds.size > MAX_TOMBSTONES) terminalIds.remove(terminalIds.first())
        publish()
        return true
    }

    /** Brings a hidden source back once it has changed in a way the user would want to see. */
    private fun reviewHidden(source: IslandSource) {
        val mark = hiddenIds[source.id] ?: return
        // A source that is not showing anyway, or has lost its content, decides nothing.
        if (!source.lifecycle.isEligible()) return
        if (mark.isOutdatedBy(source)) {
            hiddenIds.remove(source.id)
            IslandLog.log("engine", "restore ${IslandLog.ref(source.id)}: ${mark.changeIn(source)}")
        } else {
            hiddenIds[source.id] = mark.lowered(source.priority)
        }
    }

    /**
     * Lets go of the pressed buttons of [source] once its app has answered: the labels or the set
     * of its buttons are not what they were at the press. Inside the shortest dimmed time the
     * answer is only noted, see [releasePending].
     */
    private fun reviewPending(source: IslandSource) {
        if (pendingMarks.isEmpty()) return
        val signature = buttonSignature(source)
        val iterator = pendingMarks.entries.iterator()
        while (iterator.hasNext()) {
            val mark = iterator.next().value
            if (mark.sourceId != source.id || mark.signature == signature) continue
            if (mark.settling) {
                mark.answered = true
            } else {
                iterator.remove()
                IslandLog.log("engine", "a button on ${IslandLog.ref(source.id)} free again: its app answered")
            }
        }
    }

    /** Forgets the pressed buttons of a source that is gone. The caller publishes. */
    private fun dropPending(sourceId: String, why: String) {
        if (pendingMarks.isEmpty()) return
        if (pendingMarks.values.removeAll { it.sourceId == sourceId }) {
            IslandLog.log("engine", "buttons on ${IslandLog.ref(sourceId)} free again: $why")
        }
    }

    /**
     * The IDs and labels of a source's buttons as one number, so a later update can be told
     * from an answer without keeping what the buttons say.
     */
    private fun buttonSignature(source: IslandSource): Int =
        source.content.actions.fold(1) { hash, action -> 31 * (31 * hash + action.id.hashCode()) + action.label.hashCode() }

    private fun publish() {
        val eligible = orderedEligibleSources()
        unparkSelection(eligible)
        val retainedSelection = selectedSourceId?.takeIf { id -> eligible.any { it.id == id } }
        // Under a finger the pill keeps the activity it has, for as long as that one lasts.
        val follow = selectionOrigin == IslandSelectionOrigin.AUTOMATIC && !held
        if (follow || retainedSelection == null) {
            val lost = selectedSourceId
            if (retainedSelection == null && lost != null && selectionOrigin == IslandSelectionOrigin.USER && isFilteredOut(lost)) {
                parkedSelectionId = lost
                IslandLog.log("engine", "the filter took the chosen ${IslandLog.ref(lost)}, kept for later")
            }
            // The first in the order is always the leader of its group.
            selectedSourceId = eligible.firstOrNull()?.id
            selectionOrigin = IslandSelectionOrigin.AUTOMATIC
        }

        // One place per app: the selected source stands for its group, whether it leads it or
        // the user swiped to it, and every other group is shown by its leader, the first of it
        // in the order. The rest are counted in the queue and stay one sideways swipe away.
        val selectedId = selectedSourceId
        // The unread stack takes no place beside another activity: it rides on the far side of
        // that activity's pill, so it is neither a bubble nor counted among those waiting. It
        // stays in the order, so a sideways swipe still gives it the pill.
        val riding = eligible.firstOrNull { it.kind == IslandSourceKind.UNREAD && it.id != selectedId }
        val placed = if (riding == null) eligible else eligible.filter { it !== riding }
        val visible = buildList {
            val taken = HashSet<String>()
            if (selectedId != null) {
                add(selectedId)
                placed.firstOrNull { it.id == selectedId }?.let { taken += groupKey(it) }
            }
            for (source in placed) {
                if (size >= MAX_VISIBLE_SOURCES) break
                if (taken.add(groupKey(source))) add(source.id)
            }
        }
        logGroups(eligible)

        if (expandedSourceId != selectedId || selectedId == null) expandedSourceId = null
        // A pop up whose reply field is open stays the one showing, like one under a finger.
        val composingId = composingAlertId
        if (composingNoteId != null &&
            (floor > 0 || notifications?.content?.unread?.none { it.id == composingNoteId && it.open && it.content.reply?.freeForm == true } != false)
        ) {
            IslandLog.log("engine", "reply field closed with its row $composingNoteId")
            composingNoteId = null
        }
        val alert = when {
            held -> alertQueue.firstOrNull { it.id == heldAlertId }
            composingId != null -> alertQueue.firstOrNull { it.id == composingId } ?: alertQueue.firstOrNull()
            composingNoteId != null -> null
            else -> alertQueue.firstOrNull()
        }
        if (alert?.id != openedAlertId || alert?.detail == null) openedAlertId = null
        // The field belongs to a pop up that is showing, pulled open, and still takes typed text.
        if (composingId != null &&
            (alert?.id != composingId || openedAlertId != composingId || alert.detail?.reply?.freeForm != true)
        ) {
            composingAlertId = null
            IslandLog.log("alert", "reply field closed with its pop up ${IslandLog.ref(composingId)}")
        }

        val presentation = when {
            alert != null -> IslandPresentation.ALERT
            expandedSourceId != null -> IslandPresentation.EXPANDED
            visible.isEmpty() -> IslandPresentation.IDLE
            visible.size == 1 -> IslandPresentation.COMPACT
            else -> IslandPresentation.MULTIPLE
        }

        // An activity a card was opened beside does not want the Island back; a new one does.
        val undisturbed = beside.isNotEmpty() && eligible.all { it.id in beside }

        // The glance stays open while nothing else wants the Island. A finger on it keeps it
        // for as long as it is down, unless the glance itself is gone or the floor went up.
        if (glanceOpen) {
            val blocker = when {
                glance == null || floor > 0 -> glanceBlocker()
                held -> null
                undisturbed && alert == null && visible.isNotEmpty() -> null
                presentation != IslandPresentation.IDLE -> "$presentation took the Island"
                else -> glanceBlocker()
            }
            if (blocker != null) {
                glanceOpen = false
                IslandLog.log("engine", "glance closed: $blocker")
            }
        }
        val ready = glance?.takeIf { floor == 0 }
        if (notifications != null && (floor > 0 || visible.isNotEmpty() && !held && !undisturbed && composingNoteId == null)) {
            notifications = null
            IslandLog.log("engine", "notifications closed: ${if (floor > 0) "the floor is up" else "an activity took the Island"}")
        }
        if (!glanceOpen && notifications == null) beside = emptySet()
        // A pop up covers the notifications and gives them back when it goes.
        val card = if (glanceOpen) ready else notifications?.takeIf { alert == null }

        val previousVersion = observableSnapshot.value.version
        val published = IslandSnapshot(
            version = previousVersion + 1L,
            policyVersion = POLICY_VERSION,
            sourcesById = Collections.unmodifiableMap(LinkedHashMap(sourceRecords)),
            visibleIds = Collections.unmodifiableList(ArrayList(visible)),
            selectedId = selectedId,
            selectionOrigin = selectionOrigin,
            presentation = presentation,
            expandedSourceId = expandedSourceId,
            alert = alert,
            queuedCount = placed.size - visible.size,
            hiddenIds = Collections.unmodifiableSet(LinkedHashSet(hiddenIds.keys)),
            alertOpened = alert != null && openedAlertId == alert.id,
            pendingActions = if (pendingMarks.isEmpty()) emptySet() else Collections.unmodifiableSet(LinkedHashSet(pendingMarks.keys)),
            composing = if (alert != null) composingAlertId == alert.id else composingNoteId != null,
            unreadId = riding?.id,
            glance = ready,
            notifications = notifications,
        ).let { if (card != null) it.withRestCard(card).copy(behindRestCard = it.takeIf { visible.isNotEmpty() }) else it }
        observableSnapshot.value = published
        listeners.toList().forEach { it(published) }
    }

    /**
     * Ordering policy [POLICY_VERSION]: higher priority first, then the most recently started,
     * then ID for stability. A user selection is retained while its source stays eligible, so a
     * new event never silently replaces what the user chose. This is the full list, for
     * selecting and for swiping through; which of it takes a place is decided in [publish].
     * Sources under the priority floor or withheld by ID are left out ([setFloor], [setWithheld]).
     */
    private fun orderedEligibleSources(): List<IslandSource> = sourceRecords.values
        .asSequence()
        .filter { it.lifecycle.isEligible() && it.id !in hiddenIds && it.priority >= floor && it.id !in withheld }
        .sortedWith(
            compareByDescending<IslandSource> { it.priority }
                .thenByDescending { it.startedAtMillis }
                .thenBy { it.id },
        )
        .toList()

    /**
     * What shares one place in the pill and bubbles. Notifications of one app are one group and
     * the media sessions of one app are another, so a player's music and its download both
     * show. Everything else, such as the torch and charging, is a group of its own.
     */
    internal fun groupKey(source: IslandSource): String = when {
        source.kind == IslandSourceKind.MEDIA -> "media:" + source.publisherId
        source.id.startsWith(NOTIFICATION_ID_PREFIX) -> "app:" + source.publisherId
        else -> source.id
    }

    /** True when only the display filter keeps this source out: it is live and not swiped away. */
    private fun isFilteredOut(id: String): Boolean {
        val source = sourceRecords[id] ?: return false
        if (!source.lifecycle.isEligible() || id in hiddenIds) return false
        return source.priority < floor || id in withheld
    }

    /** Gives the user's choice back once the display filter lets it show again. */
    private fun unparkSelection(eligible: List<IslandSource>) {
        val parked = parkedSelectionId ?: return
        val source = sourceRecords[parked]
        when {
            // Ended, lost its content or swiped away meanwhile: there is nothing to give back.
            source == null || !source.lifecycle.isEligible() || parked in hiddenIds -> parkedSelectionId = null
            // Still filtered, or a finger is down: nothing changes under it.
            held || eligible.none { it.id == parked } -> Unit
            else -> {
                parkedSelectionId = null
                selectedSourceId = parked
                selectionOrigin = IslandSelectionOrigin.USER
                IslandLog.log("engine", "the chosen ${IslandLog.ref(parked)} may show again, selected")
            }
        }
    }

    /** One line when the groups with more than one activity change. Group keys are package names. */
    private fun logGroups(eligible: List<IslandSource>) {
        val shared = eligible.groupingBy(::groupKey).eachCount().filterValues { it > 1 }
        val line = if (shared.isEmpty()) "" else shared.entries.joinToString(" ") { "${it.key}=${it.value}" }
        if (line == loggedGroups) return
        loggedGroups = line
        IslandLog.log("engine", if (line.isEmpty()) "groups: every activity has its own place" else "groups sharing one place: $line")
    }

    private fun refused(what: String, id: String, why: String): Boolean {
        IslandLog.log("engine", "$what refused for ${IslandLog.ref(id)}: $why")
        return false
    }

    private fun validate(source: IslandSource) {
        require(source.id.isNotBlank()) { "Source ID must not be blank" }
        require(source.publisherId.isNotBlank()) { "Publisher ID must not be blank" }
        require(source.revision >= 0L) { "Source revision must be non-negative" }
    }

    private fun IslandSource.scrubIfUnavailable(): IslandSource =
        if (lifecycle == IslandLifecycle.UNAVAILABLE) {
            copy(
                content = content.copy(
                    title = "",
                    subtitle = null,
                    artwork = null,
                    actions = emptyList(),
                    progress = null,
                    accessory = IslandAccessory.None,
                ),
            )
        } else {
            this
        }

    /**
     * What a hidden source looked like when the user swiped it away. It comes back when:
     * - its title changes (a new track, a new live update stage, a different caller),
     * - its template changes (a progress turning into a call, a card turning into a timer),
     * - its priority rises above the lowest it has had while hidden (playback resuming after a
     *   pause, a timer finishing),
     * - for a call, its trailing element or its buttons change (ringing, answered, on hold).
     *
     * Ticking clocks, moving progress and a pause do not count, so music that keeps playing or
     * a timer that keeps counting stays out of the way.
     */
    internal data class HiddenMark(
        val template: IslandTemplate,
        val title: String,
        val floorPriority: Int,
        val callState: String?,
    ) {
        fun isOutdatedBy(source: IslandSource): Boolean =
            source.content.template != template ||
                source.content.title != title ||
                source.priority > floorPriority ||
                callStateOf(source) != callState

        /** Which of the rules above brought it back. Names the rule, never the words. */
        fun changeIn(source: IslandSource): String = when {
            source.content.template != template -> "template changed to ${source.content.template}"
            source.content.title != title -> "title changed"
            source.priority > floorPriority -> "priority rose from $floorPriority to ${source.priority}"
            else -> "call state changed"
        }

        fun lowered(priority: Int): HiddenMark =
            if (priority < floorPriority) copy(floorPriority = priority) else this

        companion object {
            fun of(source: IslandSource) = HiddenMark(
                template = source.content.template,
                title = source.content.title,
                floorPriority = source.priority,
                callState = callStateOf(source),
            )

            private fun callStateOf(source: IslandSource): String? {
                val content = source.content
                if (content.template != IslandTemplate.CALL) return null
                return content.accessory::class.java.simpleName + content.actions.joinToString(prefix = ":") { it.id }
            }
        }
    }

    /**
     * One pressed button that waits for its app. [signature] is [buttonSignature] at the press.
     * [settling] is true until [releasePending]; [answered] once the app changed its buttons.
     */
    private class PendingMark(val sourceId: String, val signature: Int) {
        var settling = true
        var answered = false
    }

    private fun IslandLifecycle.isEligible(): Boolean =
        this == IslandLifecycle.ACTIVE || this == IslandLifecycle.STALE

    private fun IslandLifecycle.isTerminal(): Boolean =
        this == IslandLifecycle.ENDED || this == IslandLifecycle.DISMISSED

    private fun emptySnapshot(version: Long) = IslandSnapshot(
        version = version,
        policyVersion = POLICY_VERSION,
        sourcesById = emptyMap(),
        visibleIds = emptyList(),
        selectedId = null,
        selectionOrigin = IslandSelectionOrigin.AUTOMATIC,
        presentation = IslandPresentation.IDLE,
        expandedSourceId = null,
        alert = null,
        queuedCount = 0,
    )
}
