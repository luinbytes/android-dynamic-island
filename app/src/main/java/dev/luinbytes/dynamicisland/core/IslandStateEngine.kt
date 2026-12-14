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
    const val POLICY_VERSION: String = "android-v3"
    const val MAX_VISIBLE_SOURCES: Int = 3
    private const val MAX_TOMBSTONES = 512
    private const val MAX_QUEUED_ALERTS = 4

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

    /** True while a finger is down on the Island. See [setHeld]. */
    private var held = false
    /** The pop up that was showing when the finger landed, or null when there was none. */
    private var heldAlertId: String? = null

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

        sourceRecords[source.id] = source.scrubIfUnavailable()
        reviewHidden(source)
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

        sourceRecords[id] = previous.copy(lifecycle = lifecycle, revision = revision).scrubIfUnavailable()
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

    /** Expands or collapses the selected visible source, keeping expansion bound to its ID. */
    fun setExpanded(sourceId: String, expanded: Boolean): Boolean {
        threadGuard()
        require(sourceId.isNotBlank()) { "Source ID must not be blank" }
        if (sourceId != selectedSourceId || sourceId !in snapshot.visibleIds) return false

        val nextExpandedId = if (expanded) sourceId else null
        if (expandedSourceId == nextExpandedId) return false
        expandedSourceId = nextExpandedId
        IslandLog.log(
            "engine",
            "expanded=$expanded ${IslandLog.ref(sourceId)}" +
                if (expanded && alertQueue.isNotEmpty()) " clearing ${alertQueue.size} pop ups" else "",
        )
        if (expanded) alertQueue.clear()
        publish()
        return true
    }

    /** Collapses whatever is expanded. */
    fun collapse(): Boolean {
        threadGuard()
        if (expandedSourceId == null) return false
        IslandLog.log("engine", "collapse ${IslandLog.ref(expandedSourceId)}")
        expandedSourceId = null
        publish()
        return true
    }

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

    /** Every alert that has not gone yet: the one showing first, then the ones waiting their turn. */
    val alerts: List<IslandAlert> get() = alertQueue.toList()

    /**
     * Shows a momentary banner. An alert with the same ID as the current or a queued one replaces
     * it in place. The oldest queued alerts are dropped once the queue is full.
     *
     * An open card stays expanded underneath: the banner takes over the presentation, and the
     * card is back as soon as the last alert has gone.
     */
    fun postAlert(alert: IslandAlert) {
        threadGuard()
        require(alert.id.isNotBlank()) { "Alert ID must not be blank" }
        require(alert.durationMillis > 0L) { "Alert duration must be positive" }
        val index = alertQueue.indexOfFirst { it.id == alert.id }
        if (index >= 0) {
            alertQueue[index] = alert
            IslandLog.log("alert", "replaced ${IslandLog.ref(alert.id)} at=$index of ${alertQueue.size} ms=${alert.durationMillis}")
        } else {
            alertQueue.addLast(alert)
            IslandLog.log(
                "alert",
                "queued ${IslandLog.ref(alert.id)} for=${IslandLog.ref(alert.sourceId)} ms=${alert.durationMillis} " +
                    "haptic=${alert.haptic} detail=${alert.detail != null} position=${alertQueue.size - 1} held=$held",
            )
            while (alertQueue.size > MAX_QUEUED_ALERTS + 1) {
                val dropped = alertQueue.removeAt(1)
                IslandLog.log("alert", "dropped ${IslandLog.ref(dropped.id)}: queue full")
            }
        }
        publish()
    }

    /**
     * Opens the pop up that is showing to its [IslandAlert.detail]. It stays the same pop up, in
     * the same place in the queue; only what it shows grows.
     */
    fun openAlert(id: String): Boolean {
        threadGuard()
        val shown = snapshot.alert ?: return false
        if (shown.id != id || shown.detail == null || openedAlertId == id) return false
        openedAlertId = id
        IslandLog.log("alert", "opened ${IslandLog.ref(id)} to its detail")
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
        held = false
        heldAlertId = null
        publish()
    }

    private fun terminalize(id: String, revision: Long, lifecycle: IslandLifecycle): Boolean {
        val previous = sourceRecords[id]
        if (id in terminalIds) return false
        if (previous != null && revision <= previous.revision) return false

        IslandLog.log("engine", "ended ${IslandLog.ref(id)} as $lifecycle known=${previous != null}")
        terminalIds += id
        hiddenIds -= id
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

    private fun publish() {
        val eligible = orderedEligibleSources()
        val retainedSelection = selectedSourceId?.takeIf { id -> eligible.any { it.id == id } }
        // Under a finger the pill keeps the activity it has, for as long as that one lasts.
        val follow = selectionOrigin == IslandSelectionOrigin.AUTOMATIC && !held
        if (follow || retainedSelection == null) {
            selectedSourceId = eligible.firstOrNull()?.id
            selectionOrigin = IslandSelectionOrigin.AUTOMATIC
        }

        val selectedId = selectedSourceId
        val visible = buildList {
            if (selectedId != null) add(selectedId)
            eligible.asSequence().map { it.id }.filterNot { it == selectedId }
                .take(MAX_VISIBLE_SOURCES - size).forEach(::add)
        }

        if (expandedSourceId != selectedId || selectedId == null) expandedSourceId = null
        val alert = if (held) alertQueue.firstOrNull { it.id == heldAlertId } else alertQueue.firstOrNull()
        if (alert?.id != openedAlertId || alert?.detail == null) openedAlertId = null

        val presentation = when {
            alert != null -> IslandPresentation.ALERT
            expandedSourceId != null -> IslandPresentation.EXPANDED
            visible.isEmpty() -> IslandPresentation.IDLE
            visible.size == 1 -> IslandPresentation.COMPACT
            else -> IslandPresentation.MULTIPLE
        }

        val previousVersion = observableSnapshot.value.version
        observableSnapshot.value = IslandSnapshot(
            version = previousVersion + 1L,
            policyVersion = POLICY_VERSION,
            sourcesById = Collections.unmodifiableMap(LinkedHashMap(sourceRecords)),
            visibleIds = Collections.unmodifiableList(ArrayList(visible)),
            selectedId = selectedId,
            selectionOrigin = selectionOrigin,
            presentation = presentation,
            expandedSourceId = expandedSourceId,
            alert = alert,
            queuedCount = eligible.size - visible.size,
            hiddenIds = Collections.unmodifiableSet(LinkedHashSet(hiddenIds.keys)),
            alertOpened = alert != null && openedAlertId == alert.id,
        )
        val published = observableSnapshot.value
        listeners.toList().forEach { it(published) }
    }

    /**
     * Ordering policy [POLICY_VERSION]: higher priority first, then the most recently started,
     * then ID for stability. A user selection is retained while its source stays eligible, so a
     * new event never silently replaces what the user chose.
     */
    private fun orderedEligibleSources(): List<IslandSource> = sourceRecords.values
        .asSequence()
        .filter { it.lifecycle.isEligible() && it.id !in hiddenIds }
        .sortedWith(
            compareByDescending<IslandSource> { it.priority }
                .thenByDescending { it.startedAtMillis }
                .thenBy { it.id },
        )
        .toList()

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
