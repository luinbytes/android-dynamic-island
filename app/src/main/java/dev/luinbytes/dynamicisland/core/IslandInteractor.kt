package dev.luinbytes.dynamicisland.core

import dev.luinbytes.dynamicisland.IslandRuntime

enum class IslandSwipe { LEFT, RIGHT, UP, DOWN }

/**
 * Turns gestures into state changes. The overlay and the in-app preview both call this, so a
 * gesture means the same thing everywhere. Targets are resolved at the moment of the gesture, by
 * source ID, never by slot. A host reports the lift ([touch] with false) after the gesture that
 * lift completed, so the gesture lands on what was under the finger and not on whatever waited
 * for it to leave.
 *
 * | Gesture | Pill | Open card | Pop up | Camera, with everything hidden | Camera, with nothing live |
 * |---|---|---|---|---|---|
 * | Tap | Expand, or open the app if the setting says so | Open the app | Open the app | Bring it back | |
 * | Tap, phone locked | As above; opening asks for the unlock first | Unlock, then open | Unlock, then open | Bring it back | |
 * | Touch and hold | Expand | | Expand | | Open the glance |
 * | Pull down | Expand | | Expand | Bring it back | Open the glance |
 * | Swipe up | Hide | Collapse | Dismiss | | |
 * | Swipe sideways | Next or previous; hide when it is the only one | Next or previous, still open | Dismiss | | |
 * | Touch outside | | Collapse | Dismiss, once pulled open to its full text | | |
 *
 * On the phone's status bar, the resting pill with a bubble on each side, or with the clock in it
 * and one bubble, every touch is the Island's, locked or not:
 *
 * | Gesture | Unlocked | Phone locked |
 * |---|---|---|
 * | Any touch (tap, pull, swipe, hold) that starts on the clock's bubble or on the clock's or the app icons' side of the pill, see [tapClock] | The notifications, or the status card when there are none | The same, with what the lock screen lists; one that lock screen hides the words of names its app alone |
 * | Any touch that starts on the battery's bubble, see [tapStatus], or the rest of the pill | Bring back what was hidden, or open the status card | The same, less the switches that need the unlock |
 * | Tap on a notification | Open it | Unlock, then open |
 * | Swipe on a notification, Clear all | Clear | Clear, less what the lock screen hides the words of |
 * | The arrow on a notification | All of it | All of it, less its answers and what needs the unlock; a private one unlocks first |
 *
 * None opens the phone's own shade, which a pull beside the bubbles does. While something is live
 * the two bubbles open the same cards over it, and its pill is back when the card closes.
 *
 * The glance ([IslandSnapshot.glance]) is an open card like any other once it is open: a tap
 * opens the Island app, a swipe up or a touch outside closes it. So are the notifications
 * ([IslandSnapshot.notifications]), whose rows answer their own taps and swipes.
 *
 * While the reply field of a pop up or of an expanded notification is open
 * ([IslandSnapshot.composing]) the Island answers differently, because every key on the keyboard is a touch outside the Island: a tap and a
 * hold do nothing, a touch outside closes the field only when the keyboard is known to be down
 * and nothing is typed, a swipe up closes the field and dismisses, and a sideways swipe does
 * the same unless something is typed. See [beginReply].
 *
 * A pop up expands into the card of the activity behind it. One without an activity, such as a
 * message, opens in place to its full text and buttons. [IslandSnapshot.pulledOpen] describes the
 * same outcomes for the renderer and has to stay in step with this object.
 *
 * A gesture belongs to what the finger landed on. [touch] remembers that when the finger goes
 * down, and a tap, a hold or a swipe that arrives while it is still down does nothing when
 * something else has taken its place: the call that ended under a swipe must not pass the swipe
 * on to the music that shows in its stead. A gesture with no finger down, such as a screen
 * reader's action, acts on what is showing.
 */
object IslandInteractor {
    /** True once the finger that is down has felt the tick for the gesture it is making. */
    private var ticked = false

    /** What a gesture acts on: which kind of thing is showing, and which one. */
    internal data class Target(val presentation: IslandPresentation, val id: String?) {
        override fun toString() = "$presentation ${IslandLog.ref(id)}"
    }

    /** What was showing when the finger that is down landed. Null with no finger down. */
    private var landedOn: Target? = null

    /** The thing a gesture on [snapshot] would act on. A pill is the same pill with or without bubbles beside it. */
    internal fun targetOf(snapshot: IslandSnapshot): Target = when (snapshot.presentation) {
        IslandPresentation.ALERT -> Target(IslandPresentation.ALERT, snapshot.alert?.id)
        IslandPresentation.EXPANDED -> Target(IslandPresentation.EXPANDED, snapshot.expandedSourceId)
        IslandPresentation.COMPACT, IslandPresentation.MULTIPLE -> Target(IslandPresentation.COMPACT, snapshot.selectedId)
        IslandPresentation.IDLE -> Target(IslandPresentation.IDLE, null)
    }

    /**
     * False when a finger is down and what it landed on has ended or been replaced under it. The
     * gesture [what] then does nothing at all: it was never meant for what is showing now.
     */
    private fun stillUnderFinger(what: String, snapshot: IslandSnapshot): Boolean {
        val landed = landedOn ?: return true
        // A finger the runtime gave up on, when the screen went dark, holds nothing any more.
        if (!IslandRuntime.touching) return true
        val now = targetOf(snapshot)
        if (now == landed) return true
        IslandLog.log("gesture", "$what dropped: the finger landed on $landed and $now is there now")
        return false
    }

    /** A tap on the pill, the card background or an alert. */
    fun tap() {
        val snapshot = IslandStateEngine.snapshot
        if (!stillUnderFinger("tap", snapshot)) return
        IslandRuntime.noteInteraction()
        if (snapshot.composing) {
            // The words being typed must not be thrown away by a finger that missed the field.
            IslandLog.log("gesture", "tap ignored: the reply field is open")
            return
        }
        note("tap", snapshot, "tapAction=${IslandSettingsStore.settings.tapAction}")
        when (snapshot.presentation) {
            IslandPresentation.ALERT -> open()
            IslandPresentation.EXPANDED -> if (!foldPanel(snapshot)) open()
            IslandPresentation.COMPACT, IslandPresentation.MULTIPLE -> {
                val id = snapshot.selectedId ?: return
                when (IslandSettingsStore.settings.tapAction) {
                    IslandTapAction.EXPAND -> pullOpen()
                    IslandTapAction.OPEN_APP -> if (IslandRuntime.isLocked()) {
                        // Behind the lock screen nobody would see the app: unlock first.
                        if (!openNow(snapshot)) pullOpen()
                    } else if (!IslandRuntime.open(id)) {
                        pullOpen()
                    }
                }
            }
            IslandPresentation.IDLE -> restoreHidden(snapshot)
        }
    }

    /** A tap on the card beside an open panel is a tap away from it, not one that opens the app. */
    private fun foldPanel(snapshot: IslandSnapshot): Boolean {
        val id = snapshot.expandedSourceId ?: return false
        val panel = snapshot.sourcesById[id]?.content?.glance?.status?.panel ?: return false
        return hold(id, panel.id)
    }

    /** A touch on the clock or the app icons of the status bar: the phone's notifications, or what [tapStatus] opens when there are none. */
    fun tapClock() {
        val snapshot = IslandStateEngine.snapshot
        if (!stillUnderFinger("tap on the clock", snapshot)) return
        IslandRuntime.noteInteraction()
        note("tap on the clock", snapshot)
        when {
            snapshot.presentation == IslandPresentation.IDLE && IslandRuntime.openNotifications() -> feedback()
            isPill(snapshot) && IslandStateEngine.besideActivity(IslandRuntime::openNotifications) -> feedback()
            else -> tapStatus()
        }
    }

    /** A touch on the battery's bubble of the status bar: what a pull opens at rest, and beside an activity the status card. */
    fun tapStatus() {
        val snapshot = IslandStateEngine.snapshot
        if (!stillUnderFinger("tap on the status", snapshot)) return
        if (!isPill(snapshot)) {
            swipe(IslandSwipe.DOWN)
            return
        }
        IslandRuntime.noteInteraction()
        note("tap on the status", snapshot)
        if (IslandStateEngine.besideActivity { IslandStateEngine.setExpanded(IslandGlance.ID, true) }) feedback()
    }

    private fun isPill(snapshot: IslandSnapshot): Boolean =
        snapshot.presentation == IslandPresentation.COMPACT || snapshot.presentation == IslandPresentation.MULTIPLE

    /** Touch and hold expands a pill or a pop up, whatever a tap is set to do. */
    fun longPress() {
        if (!stillUnderFinger("long press", IslandStateEngine.snapshot)) return
        if (IslandStateEngine.snapshot.composing) return
        note("long press", IslandStateEngine.snapshot)
        pullOpen()
    }

    /**
     * Opens the app behind whatever is showing. A tap on a card or a pop up does this, and so
     * does the "Open" action a screen reader offers on a pill. Returns false when there is
     * nothing to open.
     */
    fun open(): Boolean {
        val opened = openNow(IslandStateEngine.snapshot)
        IslandLog.log("gesture", "open app result=$opened")
        return opened
    }

    /** What a tap opens: IDs only, so it can still be found after the phone was unlocked. */
    private data class OpenTarget(val presentation: IslandPresentation, val alertId: String?, val sourceId: String?)

    /**
     * Opens what [snapshot] shows. On a locked phone the app would start behind the lock
     * screen, where nobody sees it: the phone's unlock prompt comes up first and the app opens
     * once the phone is unlocked. A pop up stays until then, and is dismissed with the open.
     */
    private fun openNow(snapshot: IslandSnapshot): Boolean {
        IslandRuntime.noteInteraction()
        val target = when (snapshot.presentation) {
            IslandPresentation.ALERT -> {
                val alert = snapshot.alert ?: return false
                OpenTarget(IslandPresentation.ALERT, alert.id, alert.sourceId)
            }
            IslandPresentation.EXPANDED -> {
                val id = snapshot.expandedSourceId ?: return false
                if (snapshot.sourcesById[id]?.content?.canOpen != true) return false
                OpenTarget(IslandPresentation.EXPANDED, null, id)
            }
            IslandPresentation.COMPACT, IslandPresentation.MULTIPLE ->
                OpenTarget(IslandPresentation.COMPACT, null, snapshot.selectedId ?: return false)
            IslandPresentation.IDLE -> return false
        }
        // A pop up with nothing behind it only goes away; there is nothing to unlock for.
        if (target.sourceId == null || !IslandRuntime.isLocked()) return openTarget(target)
        IslandLog.log("gesture", "open ${IslandLog.ref(target.sourceId)} waits for the phone to be unlocked")
        IslandRuntime.haptic(IslandHaptic.LIGHT)
        // Where the prompt cannot start, the app is opened as before there was a prompt. That
        // counts as opened, so a tap does not go on to expand the card as well.
        var openedInstead = false
        val asked = IslandRuntime.requestUnlock(
            "open ${IslandLog.ref(target.sourceId)}",
            orElse = { openedInstead = openTarget(target) },
        ) {
            val opened = openTarget(target)
            IslandLog.log("gesture", "open app after unlock result=$opened")
        }
        return asked || openedInstead
    }

    private fun openTarget(target: OpenTarget): Boolean = when (target.presentation) {
        IslandPresentation.ALERT -> {
            val sourceId = target.sourceId
            // A card left open under the pop up must not come back over the app being opened.
            if (sourceId != null) IslandStateEngine.collapse()
            target.alertId?.let { IslandRuntime.dismissByUser(it, sourceId) }
            sourceId != null && IslandRuntime.open(sourceId)
        }
        IslandPresentation.EXPANDED -> {
            val opened = target.sourceId?.let(IslandRuntime::open) == true
            if (opened) IslandStateEngine.collapse()
            opened
        }
        else -> target.sourceId?.let(IslandRuntime::open) == true
    }

    /**
     * A tap on a detached bubble brings that activity into the pill. A tap on the faces of the
     * unread stack riding beside the activity in the pill goes one step further and opens the
     * stack's card, which is where those faces lead.
     */
    fun tapBubble(sourceId: String) {
        IslandRuntime.noteInteraction()
        val riding = IslandStateEngine.snapshot.unreadId == sourceId
        val selected = IslandStateEngine.select(sourceId)
        val opened = riding && selected && IslandStateEngine.setExpanded(sourceId, true)
        IslandLog.log("gesture", "${if (riding) "unread faces" else "bubble"} tap ${IslandLog.ref(sourceId)} selected=$selected opened=$opened")
        if (selected) feedback()
    }

    fun swipe(direction: IslandSwipe): Boolean {
        val snapshot = IslandStateEngine.snapshot
        if (!stillUnderFinger("swipe $direction", snapshot)) return false
        IslandRuntime.noteInteraction()
        note("swipe $direction", snapshot)
        if (snapshot.composing) {
            when (direction) {
                // Nothing further to open.
                IslandSwipe.DOWN -> return true
                // A finger moving along the words it typed is not asking to throw them away.
                IslandSwipe.LEFT, IslandSwipe.RIGHT -> if (IslandRuntime.replyHasText) {
                    IslandLog.log("gesture", "swipe $direction dropped: the reply field has text")
                    return false
                }
                IslandSwipe.UP -> Unit
            }
            endReply("swipe $direction")
        }
        when (snapshot.presentation) {
            IslandPresentation.ALERT -> when (direction) {
                IslandSwipe.DOWN -> pullOpen()
                else -> snapshot.alert?.let { IslandRuntime.dismissByUser(it.id, it.sourceId) }
            }
            IslandPresentation.EXPANDED -> when (direction) {
                IslandSwipe.UP -> IslandStateEngine.collapse()
                // The card stays open and shows the next activity; with only one there is nothing to do.
                // The glance and the notifications have no neighbours, also beside an activity.
                IslandSwipe.LEFT -> if (!snapshot.restCardOpen && IslandStateEngine.cycle(1, keepExpanded = true)) feedback()
                IslandSwipe.RIGHT -> if (!snapshot.restCardOpen && IslandStateEngine.cycle(-1, keepExpanded = true)) feedback()
                IslandSwipe.DOWN -> Unit
            }
            IslandPresentation.COMPACT, IslandPresentation.MULTIPLE -> when (direction) {
                IslandSwipe.LEFT -> if (!IslandStateEngine.cycle(1)) hideSelected(snapshot)
                IslandSwipe.RIGHT -> if (!IslandStateEngine.cycle(-1)) hideSelected(snapshot)
                IslandSwipe.UP -> hideSelected(snapshot)
                IslandSwipe.DOWN -> pullOpen()
            }
            // Sideways comes only from the resting pill that carries the status bar.
            IslandPresentation.IDLE -> if (direction != IslandSwipe.UP) {
                if (snapshot.idleBecauseHidden) restoreHidden(snapshot) else pullOpen()
            }
        }
        return true
    }

    /**
     * A finger went down on the Island ([down] true) or the last one lifted, whatever the gesture
     * turns out to be. While it is down nothing times out, closes or is replaced under it, and
     * what it landed on is the only thing its gesture can act on.
     */
    fun touch(down: Boolean) {
        // The tick belongs to one touch. A drag that was armed and then taken back must not
        // silence the next gesture, which may come from a screen reader with no finger at all.
        ticked = false
        // Taken before the runtime hears of it: a second report of the same finger changes nothing.
        if (!down) {
            landedOn = null
        } else if (landedOn == null || !IslandRuntime.touching) {
            landedOn = targetOf(IslandStateEngine.snapshot)
        }
        IslandRuntime.noteTouch(down)
    }

    /**
     * The finger dragged the Island past the point where letting go completes the gesture. The
     * tick is felt here, at that point, and not a second time when the gesture then lands.
     */
    fun dragTick() {
        IslandLog.log("gesture", "drag passed the point where letting go commits")
        IslandRuntime.haptic(IslandHaptic.LIGHT)
        ticked = true
    }

    /**
     * A touch landed outside the Island's window. Closes the open card, also one waiting under a
     * pop up, and a pop up that was pulled open to its full text: that is as much an open card
     * to the person looking at it. A pop up in its short form is left to run its time.
     */
    fun outsideTouch() {
        // A second finger elsewhere must not close what the first one is holding.
        if (IslandRuntime.touching) {
            IslandLog.log("gesture", "outside touch ignored: a finger is on the Island")
            return
        }
        if (IslandStateEngine.snapshot.composing) {
            // Every key pressed on the keyboard arrives here, and since Android 12 without a
            // position, so it cannot be told from a touch on the app underneath. Only when the
            // keyboard is known to be down can this be a touch on the app, and only an empty
            // field is given up for it.
            val keyboard = IslandRuntime.replyKeyboardShown
            if (keyboard != false || IslandRuntime.replyHasText) return
            endReply("outside touch with the keyboard down and nothing typed")
        }
        closeOpened("outside touch")
    }

    /**
     * A finger landed inside the Island's window but on nothing: not the body, not a bubble. The
     * window has to be a little larger than what it shows, and to the user that margin is outside.
     * The host has already reported this finger with [touch], so being held does not stop it.
     */
    fun touchBeside() {
        if (IslandStateEngine.snapshot.composing) {
            if (IslandRuntime.replyHasText) {
                IslandLog.log("gesture", "touch beside the body ignored: the reply field has text")
                return
            }
            endReply("touch beside the body")
        }
        closeOpened("touch beside the body")
    }

    private fun closeOpened(why: String) {
        val snapshot = IslandStateEngine.snapshot
        // A touch anywhere else on the screen arrives here too, so only one that closes something is a line.
        if (snapshot.expandedSourceId != null || snapshot.alertOpened) note(why, snapshot, "closing")
        IslandStateEngine.collapse()
        if (snapshot.alertOpened) snapshot.alert?.let { IslandRuntime.dismissByUser(it.id, it.sourceId) }
    }

    /**
     * A button on a card, a pop up or a wing was pressed. A button that is switched off, or that
     * still waits for its app after an earlier press, does nothing: the press is not passed on.
     * A press that went to another app leaves the button waiting until that app answers, see
     * [IslandStateEngine.markPending]. A press that was refused marks nothing.
     */
    fun action(sourceId: String, actionId: String): Boolean {
        IslandRuntime.noteInteraction()
        val snapshot = IslandStateEngine.snapshot
        if (snapshot.isPending(sourceId, actionId)) {
            IslandLog.log("gesture", "button $actionId on ${IslandLog.ref(sourceId)} ignored: still waiting for its app")
            return false
        }
        if (IslandStateEngine.buttonsJustChanged(sourceId)) {
            IslandLog.log("gesture", "button $actionId on ${IslandLog.ref(sourceId)} ignored: the buttons changed a moment ago")
            return false
        }
        if (snapshot.sourcesById[sourceId]?.content?.actions?.any { it.id == actionId && !it.enabled } == true) {
            IslandLog.log("gesture", "button $actionId on ${IslandLog.ref(sourceId)} ignored: switched off")
            return false
        }
        // The Reply button of a pulled open message opens the field to type in. Where it
        // cannot, the press goes on to the app as before, which opens the conversation.
        if (isReplyButton(snapshot, sourceId, actionId) && beginReply()) return true
        val unlocksAsked = IslandRuntime.unlockRequests
        val performed = IslandRuntime.performAction(sourceId, actionId)
        if (!performed && IslandRuntime.unlockRequests != unlocksAsked) {
            // Not refused: the phone's unlock prompt is up and the press is sent once it is unlocked.
            IslandLog.log("gesture", "button $actionId on ${IslandLog.ref(sourceId)} waits for the phone to be unlocked")
            IslandRuntime.haptic(IslandHaptic.LIGHT)
            return false
        }
        val waiting = performed && IslandRuntime.awaitAnswer(sourceId, actionId)
        IslandLog.log("gesture", "button $actionId on ${IslandLog.ref(sourceId)} performed=$performed waiting=$waiting")
        IslandRuntime.haptic(if (performed) IslandHaptic.CONFIRM else IslandHaptic.NONE)
        // A press that brought up a message pulled open, such as Reply on the unread stack,
        // goes on to its reply field, as that message's own Reply button would.
        if (performed && opensReplyField(snapshot, IslandStateEngine.snapshot)) beginReply()
        return performed
    }

    /** True when [after] shows a pop up pulled open, to be answered by typing, that [before] did not. */
    private fun opensReplyField(before: IslandSnapshot, after: IslandSnapshot): Boolean {
        val shown = after.alert?.takeIf { after.alertOpened && !after.composing } ?: return false
        if (before.alert?.id == shown.id && before.alertOpened) return false
        return shown.detail?.reply?.freeForm == true
    }

    /**
     * One of the ready answers under a pulled open message was tapped ([fromChoice]), or an
     * answer was typed into its reply field, and is sent through the app's own reply button.
     * Never on a locked phone. The debug report says that an answer went and how, never what
     * it said. A typed answer that could not be handed over stays in its field, and the phone
     * buzzes to say so.
     */
    fun reply(sourceId: String, actionId: String, text: String, fromChoice: Boolean): Boolean {
        IslandRuntime.noteInteraction()
        val how = if (fromChoice) "choice" else "typed"
        if (IslandRuntime.isLocked()) {
            IslandLog.log("gesture", "reply on ${IslandLog.ref(sourceId)} via $how refused: the phone is locked")
            return false
        }
        val sent = IslandRuntime.reply(sourceId, actionId, text, fromChoice)
        IslandLog.log("gesture", "reply on ${IslandLog.ref(sourceId)} via $how sent=$sent")
        IslandRuntime.haptic(
            when {
                sent -> IslandHaptic.CONFIRM
                fromChoice -> IslandHaptic.NONE
                else -> IslandHaptic.ALERT
            },
        )
        return sent
    }

    /** True when [actionId] is the button that takes typed text on what [snapshot] shows open. */
    private fun isReplyButton(snapshot: IslandSnapshot, sourceId: String, actionId: String): Boolean =
        snapshot.replyOn(sourceId)?.let { it.freeForm && it.actionId == actionId } == true

    /** The keyboard did not come up for the open reply field: the conversation opens in its app instead. */
    fun replyInApp() {
        val card = IslandStateEngine.snapshot.takeIf { it.openNote != null }
        endReply("the keyboard did not come up")
        if (card != null) action(card.expandedSourceId!!, card.openNote!!.id) else open()
    }

    /**
     * Stands in for "the Island's window can take the keyboard" in unit tests. Null asks the
     * overlay.
     */
    @Volatile
    internal var canTypeForTest: Boolean? = null

    /**
     * Opens the reply field of the pop up that is showing, or of the notification expanded on its
     * card, so an answer can be typed without leaving the app in front. Returns false, and changes nothing, when it cannot:
     *
     * - on a locked phone, where a window that takes the keyboard has no business;
     * - with "Reply from pop ups" switched off;
     * - where the Island's window was not given the keyboard before, see
     *   [dev.luinbytes.dynamicisland.overlay.IslandOverlay.replyBlockedReason];
     * - when nothing that is open takes typed text.
     *
     * The caller then does what the button did before there was a field: it opens the app.
     */
    fun beginReply(): Boolean {
        IslandRuntime.noteInteraction()
        val forTest = canTypeForTest
        val why = when {
            IslandRuntime.isLocked() || IslandRuntime.deviceLocked -> "the phone is locked"
            !IslandSettingsStore.settings.quickReply -> "Reply from pop ups is off"
            forTest == false -> "the keyboard is not available"
            forTest == true -> null
            else -> dev.luinbytes.dynamicisland.overlay.IslandOverlay.replyBlockedReason()
        }
        if (why != null) {
            IslandLog.log("gesture", "reply field not opened: $why. The button opens the app instead")
            return false
        }
        val opened = IslandStateEngine.beginReply()
        IslandLog.log("gesture", "reply field opened=$opened")
        if (opened) feedback()
        return opened
    }

    /**
     * Closes the reply field and gives the keyboard back to the app in front. What it was on stays
     * open, with its buttons. [why] is for the debug report. Safe to call at any time.
     */
    fun endReply(why: String): Boolean {
        val closed = IslandStateEngine.endReply()
        if (closed) IslandLog.log("gesture", "reply field closed: $why")
        return closed
    }

    /** The reply field changed and holds something ([hasText]) or nothing. Never what it holds. */
    fun typing(hasText: Boolean) = IslandRuntime.noteTyping(hasText)

    fun seek(sourceId: String, positionMs: Long): Boolean {
        IslandRuntime.noteInteraction()
        val sought = IslandRuntime.seek(sourceId, positionMs)
        IslandLog.log("gesture", "seek ${IslandLog.ref(sourceId)} to ${positionMs}ms done=$sought")
        return sought
    }

    /**
     * A finger on a level bar chose [value]. It arrives for every step of a drag, so the card
     * stays open under the finger, and the debug log hears of a drag once, not of each step.
     */
    fun level(sourceId: String, value: Int): Boolean {
        IslandRuntime.noteInteraction()
        return dragged(IslandLog.ref(sourceId), value, IslandRuntime.setLevel(sourceId, value))
    }

    /** The same for one [IslandGlance.Slider] of the open panel. */
    fun slide(sourceId: String, sliderId: String, value: Int): Boolean {
        IslandRuntime.noteInteraction()
        return dragged(sliderId, value, IslandRuntime.setSlider(sourceId, sliderId, value))
    }

    /** The switch [actionId] of the status card was held, or the one whose controls are open was tapped. */
    fun hold(sourceId: String, actionId: String): Boolean {
        IslandRuntime.noteInteraction()
        val held = IslandRuntime.hold(sourceId, actionId)
        IslandLog.log("gesture", "hold on switch $actionId done=$held")
        if (held) IslandRuntime.haptic(IslandHaptic.LIGHT)
        return held
    }

    private fun dragged(what: String, value: Int, set: Boolean): Boolean {
        val now = android.os.SystemClock.elapsedRealtime()
        if (what != levelLoggedFor || set != levelLoggedSet || now - levelLoggedAt >= LEVEL_LOG_GAP_MS) {
            IslandLog.log("gesture", "level $what to $value set=$set")
        }
        levelLoggedFor = what
        levelLoggedSet = set
        levelLoggedAt = now
        return set
    }

    private var levelLoggedFor: String? = null
    private var levelLoggedSet = false
    private var levelLoggedAt = 0L

    /** A drag is one line in the debug log: steps closer together than this belong to the same one. */
    private const val LEVEL_LOG_GAP_MS = 1_000L

    /** Opens the pill or the pop up that is showing to its fuller form, or the resting Island to the glance. */
    private fun pullOpen() {
        val snapshot = IslandStateEngine.snapshot
        IslandRuntime.noteInteraction()
        // The renderer was shown this outcome; anything it was not shown must not happen.
        val goal = snapshot.pulledOpen(IslandRuntime.deviceLocked)
        if (goal == null) {
            IslandLog.log("gesture", "pull open: nothing to open from ${snapshot.presentation} locked=${IslandRuntime.deviceLocked}")
            return
        }
        val alert = snapshot.alert
        val opened = when {
            alert == null -> goal.expandedSourceId?.let { IslandStateEngine.setExpanded(it, true) } == true
            goal.alert != null -> IslandStateEngine.openAlert(alert.id)
            else -> goal.expandedSourceId?.let(::expandFromPopUp) == true
        }
        IslandLog.log(
            "gesture",
            "pull open to ${goal.presentation} expanded=${IslandLog.ref(goal.expandedSourceId)} " +
                "alert=${IslandLog.ref(goal.alert?.id)} done=$opened",
        )
        if (opened) feedback()
    }

    /**
     * The activity behind a pop up takes the pill, hidden or not, and opens. Its own pop ups and
     * the ordinary ones give way to it. A ringing alarm or a call of another activity does not:
     * it covers the card and gives it back when it goes.
     */
    private fun expandFromPopUp(sourceId: String): Boolean {
        IslandStateEngine.setHidden(sourceId, false)
        IslandStateEngine.select(sourceId)
        IslandStateEngine.setExpanded(sourceId, true)
        IslandStateEngine.dismissAlerts { it.sourceId == sourceId || !it.urgent }
        return IslandStateEngine.snapshot.expandedSourceId == sourceId
    }

    /** A tap or pull down on the camera area, while everything is hidden, brings it all back. */
    private fun restoreHidden(snapshot: IslandSnapshot) {
        if (!snapshot.idleBecauseHidden) {
            IslandLog.log("gesture", "restore: nothing is hidden")
            return
        }
        if (IslandStateEngine.restoreHidden()) feedback()
    }

    private fun hideSelected(snapshot: IslandSnapshot) {
        val id = snapshot.selectedId ?: return
        if (IslandStateEngine.setHidden(id, true)) feedback()
    }

    /** What the gesture found when it arrived: IDs and state only. */
    private fun note(what: String, snapshot: IslandSnapshot, extra: String = "") {
        IslandLog.log(
            "gesture",
            "$what on ${snapshot.presentation} selected=${IslandLog.ref(snapshot.selectedId)} " +
                "alert=${IslandLog.ref(snapshot.alert?.id)} visible=${snapshot.visibleIds.size} " +
                "hidden=${snapshot.hiddenIds.size} $extra".trimEnd(),
        )
    }

    /** The light tick for a gesture that did something, unless [dragTick] already played it. */
    private fun feedback() {
        if (!ticked) IslandRuntime.haptic(IslandHaptic.LIGHT)
        ticked = false
    }
}
