package dev.luinbytes.dynamicisland.ui.scene

import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandLifecycle
import dev.luinbytes.dynamicisland.core.IslandPalette
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandSelectionOrigin
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSnapshot
import dev.luinbytes.dynamicisland.core.IslandSource
import dev.luinbytes.dynamicisland.core.IslandSourceKind
import dev.luinbytes.dynamicisland.core.IslandStateEngine
import dev.luinbytes.dynamicisland.core.IslandTemplate
import dev.luinbytes.dynamicisland.geometry.DevicePresets
import dev.luinbytes.dynamicisland.geometry.IslandLayouts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** Every running activity is either drawn or counted in a "+N", whatever fits on the display. */
class SceneStageTest {

    private fun content(title: String) = IslandContent(
        template = IslandTemplate.STATUS,
        icon = IslandIcon.Glyph(IslandGlyph.TIMER),
        accent = IslandPalette.TIMER,
        title = title,
        // The widest thing the pill carries, which leaves the least room for bubbles.
        accessory = IslandAccessory.Countdown(60_000L),
    )

    private fun snapshot(visible: Int, queued: Int = 0, presentation: IslandPresentation? = null): IslandSnapshot {
        val sources = List(visible) { i ->
            IslandSource(
                id = "case:$i",
                kind = IslandSourceKind.OTHER,
                lifecycle = IslandLifecycle.ACTIVE,
                revision = 1L,
                publisherId = "test",
                startedAtMillis = 0L,
                updatedAtMillis = 0L,
                content = content("Activity $i"),
            )
        }
        return IslandSnapshot(
            version = 1L,
            policyVersion = IslandStateEngine.POLICY_VERSION,
            sourcesById = sources.associateBy { it.id },
            visibleIds = sources.map { it.id },
            selectedId = sources.firstOrNull()?.id,
            selectionOrigin = IslandSelectionOrigin.AUTOMATIC,
            presentation = presentation ?: when (visible) {
                0 -> IslandPresentation.IDLE
                1 -> IslandPresentation.COMPACT
                else -> IslandPresentation.MULTIPLE
            },
            expandedSourceId = sources.firstOrNull()?.id.takeIf { presentation == IslandPresentation.EXPANDED },
            alert = null,
            queuedCount = queued,
        )
    }

    @Test
    fun queuedAndUnplacedActivitiesAreBothCounted() {
        assertEquals(0, undrawnActivities(snapshot(visible = 3), placedBubbles = 2))
        assertEquals("one bubble did not fit", 1, undrawnActivities(snapshot(visible = 3), placedBubbles = 1))
        assertEquals("no bubble fits", 2, undrawnActivities(snapshot(visible = 3), placedBubbles = 0))
        assertEquals(4, undrawnActivities(snapshot(visible = 3, queued = 2), placedBubbles = 0))
        assertEquals(2, undrawnActivities(snapshot(visible = 3, queued = 2), placedBubbles = 2))
        assertEquals("more room than bubbles", 0, undrawnActivities(snapshot(visible = 2), placedBubbles = 2))
        assertEquals(0, undrawnActivities(snapshot(visible = 1), placedBubbles = 0))
    }

    @Test
    fun onEveryDisplayEachActivityIsDrawnOrCounted() {
        val settings = IslandSettings()
        for (display in DevicePresets.all) {
            for (visible in 1..IslandStateEngine.MAX_VISIBLE_SOURCES) {
                for (queued in 0..2) {
                    val snapshot = snapshot(visible, queued)
                    val target = IslandLayouts.target(snapshot, display, settings)
                    val stage = resolveStage(snapshot, target, locked = false)
                    val where = "${display.name}, $visible visible, $queued queued"
                    if (!target.visible) {
                        assertNull(where, stage)
                        continue
                    }
                    assertNotNull(where, stage)
                    val placed = minOf(snapshot.bubbleIds.size, target.bubbles.size)
                    val onBubble = if (placed > 0) undrawnActivities(snapshot, placed) else 0
                    // The pill, the placed bubbles, and one "+N" somewhere for all the rest.
                    assertEquals(where, snapshot.eligibleCount, 1 + placed + onBubble + stage!!.uncounted)
                    if (placed > 0) assertEquals("$where: the bubble carries the count", 0, stage.uncounted)
                }
            }
        }
    }

    @Test
    fun aCardNeverCarriesTheCount() {
        val snapshot = snapshot(visible = 3, queued = 2, presentation = IslandPresentation.EXPANDED)
        val target = IslandLayouts.target(snapshot, DevicePresets.centerHole, IslandSettings())
        assertEquals(0, resolveStage(snapshot, target, locked = false)!!.uncounted)
    }

    @Test
    fun aStageNamesOnlyItsOwnWaitingButtons() {
        val display = DevicePresets.centerHole
        val card = Cases.snapshot(IslandPresentation.EXPANDED, listOf(Cases.downloadWithActions, Cases.torchWithActions))
        val pressed = card.copy(
            pendingActions = setOf(
                dev.luinbytes.dynamicisland.core.pendingKey("case:0", "pause"),
                // Another activity's button, and one this card no longer has.
                dev.luinbytes.dynamicisland.core.pendingKey("case:1", "off"),
                dev.luinbytes.dynamicisland.core.pendingKey("case:0", "gone"),
            ),
        )
        fun stage(snapshot: IslandSnapshot) = resolveStage(snapshot, IslandLayouts.target(snapshot, display, IslandSettings()), locked = false)!!
        assertEquals(setOf("pause"), stage(pressed).pending)
        assertEquals(emptySet<String>(), stage(card).pending)
        // Nothing but the set differs, so the card neither moves nor changes size.
        assertEquals(stage(card), stage(pressed).copy(pending = emptySet()))
        // The pill has no buttons to dim.
        assertEquals(emptySet<String>(), stage(pressed.copy(presentation = IslandPresentation.COMPACT, expandedSourceId = null)).pending)
    }

    private fun stale(snapshot: IslandSnapshot, vararg ids: String) = snapshot.copy(
        sourcesById = snapshot.sourcesById.mapValues { (id, source) ->
            if (id in ids) source.copy(lifecycle = IslandLifecycle.STALE) else source
        },
    )

    private fun stageOf(snapshot: IslandSnapshot) =
        resolveStage(snapshot, IslandLayouts.target(snapshot, DevicePresets.centerHole, IslandSettings()), locked = false)!!

    @Test
    fun aStageIsStaleWhenItsActivityStoppedUpdating() {
        val pill = snapshot(visible = 1)
        assertEquals(false, stageOf(pill).stale)
        assertEquals(true, stageOf(stale(pill, "case:0")).stale)
        val card = snapshot(visible = 1, presentation = IslandPresentation.EXPANDED)
        assertEquals(false, stageOf(card).stale)
        assertEquals(true, stageOf(stale(card, "case:0")).stale)
        // Only the activity in the body counts: a stale bubble dims itself.
        assertEquals(false, stageOf(stale(snapshot(visible = 3), "case:1", "case:2")).stale)
    }

    @Test
    fun staleChangesNothingButTheFlag() {
        // Same place, same size, same rows: the dimming is all there is to it.
        for (presentation in listOf(IslandPresentation.COMPACT, IslandPresentation.EXPANDED)) {
            val fresh = snapshot(visible = 1, presentation = presentation)
            assertEquals(stageOf(fresh), stageOf(stale(fresh, "case:0")).copy(stale = false))
        }
    }

    @Test
    fun onlyAScreenReaderIsToldThatAnActivityStoppedUpdating() {
        val pill = snapshot(visible = 1)
        assertEquals("Compact", stageDescription(stageOf(pill)))
        assertEquals("Compact, No update for a while", stageDescription(stageOf(stale(pill, "case:0"))))
        val card = snapshot(visible = 1, presentation = IslandPresentation.EXPANDED)
        assertEquals("Expanded", stageDescription(stageOf(card)))
        assertEquals("Expanded, No update for a while", stageDescription(stageOf(stale(card, "case:0"))))
        // Nothing is written on the Island: the content is what the app last published.
        val content = stageOf(stale(card, "case:0")).content
        assertEquals(stageOf(card).content, content)
        assertEquals(false, listOfNotNull(content.title, content.subtitle).any { it.contains("update", ignoreCase = true) })
    }

    @Test
    fun aStaleBubbleShowsNoRing() {
        val amount = dev.luinbytes.dynamicisland.core.IslandProgress.Fraction(0.4f)
        assertEquals(true, bubbleHasRing(amount, BubbleBadge.NONE))
        assertEquals(true, bubbleHasRing(amount, BubbleBadge.CORNER))
        // A ring would state an amount nobody vouches for any more.
        assertEquals(false, bubbleHasRing(amount, BubbleBadge.NONE, stale = true))
        assertEquals(false, bubbleHasRing(amount, BubbleBadge.CORNER, stale = true))
    }

    @Test
    fun aPopUpIsNeverStale() {
        val alert = dev.luinbytes.dynamicisland.core.IslandAlert("case:alert", content("Arrived"), sourceId = "case:0")
        val snapshot = stale(snapshot(visible = 1, presentation = IslandPresentation.ALERT).copy(alert = alert), "case:0")
        assertEquals(false, stageOf(snapshot).stale)
        assertEquals("Pop up", stageDescription(stageOf(snapshot)))
    }

    private fun stageOf(snapshot: IslandSnapshot, locked: Boolean) =
        resolveStage(snapshot, IslandLayouts.target(snapshot, DevicePresets.centerHole, IslandSettings(), locked), locked)!!

    private fun popUp(alert: dev.luinbytes.dynamicisland.core.IslandAlert) =
        Cases.snapshot(IslandPresentation.ALERT, emptyList(), alert = alert)

    @Test
    fun aWingIsReadWithTheValueBesideTheCamera() {
        val charging = dev.luinbytes.dynamicisland.core.IslandAlert("device:charging", IslandSamples.chargingAlert())
        val stage = stageOf(popUp(charging))
        assertEquals(true, stage.isWing)
        assertEquals("Charging, 54%", stageLabel(stage))
    }

    @Test
    fun aCardIsReadAsItIsDrawnAndNothingIsSaidTwice() {
        val torch = stageOf(Cases.snapshot(IslandPresentation.EXPANDED, listOf(Cases.torch)))
        // "Torch / On" with "On" in the corner is one "On" to the eye and to the ear.
        assertEquals("Torch, On", stageLabel(torch))
        val message = stageLabel(stageOf(Cases.snapshot(IslandPresentation.EXPANDED, listOf(Cases.message))))
        assertEquals(true, message.startsWith("Messages, Priya Raman, Running ten minutes late"))
        val media = stageLabel(stageOf(Cases.snapshot(IslandPresentation.EXPANDED, listOf(IslandSamples.media()))))
        assertEquals(true, media.contains("Night Drive") && media.contains("The Lighthouse Keepers"))
        assertEquals("each said once", 1, Regex("Night Drive").findAll(media).count())
    }

    @Test
    fun aPillIsReadAsItsActivityWithTheValueItShows() {
        assertEquals("Charging, 54%", stageLabel(stageOf(Cases.snapshot(IslandPresentation.COMPACT, listOf(IslandSamples.chargingAlert())))))
        val media = stageLabel(stageOf(Cases.snapshot(IslandPresentation.COMPACT, listOf(IslandSamples.media()))))
        assertEquals("Night Drive, The Lighthouse Keepers", media)
        assertEquals("Pasta, Running, 1:08:42", stageLabel(stageOf(Cases.snapshot(IslandPresentation.COMPACT, listOf(Cases.pausedTimer)))))
    }

    @Test
    fun aRunningClockIsNeverPartOfWhatIsRead() {
        for (presentation in listOf(IslandPresentation.COMPACT, IslandPresentation.EXPANDED)) {
            val label = stageLabel(stageOf(Cases.snapshot(presentation, listOf(IslandSamples.timer()))))
            assertEquals(label, false, label.any { it.isDigit() })
            assertEquals(label, true, label.contains("Pasta"))
        }
    }

    @Test
    fun aLockedPrivatePopUpIsReadAsWhoItIsFromAndNothingElse() {
        val private = Cases.messageAlert.copy(content = Cases.message)
        for (snapshot in listOf(popUp(private), Cases.snapshot(IslandPresentation.EXPANDED, listOf(Cases.message)))) {
            val stage = stageOf(snapshot, locked = true)
            assertEquals(true, stage.redacted)
            val label = stageLabel(stage)
            assertEquals("Messages, 1 new", label)
            for (word in listOf("Priya", "Raman", "late", "seat", "window")) assertEquals(label, false, label.contains(word, ignoreCase = true))
        }
        // Unlocked, the same pop up is read in full.
        assertEquals(true, stageLabel(stageOf(popUp(private), locked = false)).contains("Priya Raman"))
    }

    @Test
    fun onlyThePhonesOwnPopUpsAreReadOutAndOnlyAsTheyArrive() {
        val device = dev.luinbytes.dynamicisland.sources.DeviceSource.spokenAlert(
            dev.luinbytes.dynamicisland.sources.device.DeviceAlertSpec(
                id = "device:charging",
                title = "Charging",
                label = "62%",
                glyph = IslandGlyph.BOLT,
                accent = IslandPalette.CHARGE,
            ),
        )
        assertEquals(true, device.announce)
        assertEquals(true, stageOf(popUp(device)).announce)
        assertEquals("Charging, 62%", stageLabel(stageOf(popUp(device))))
        // An app's notification was announced by Android itself.
        assertEquals(false, Cases.messageAlert.announce)
        assertEquals(false, stageOf(popUp(Cases.messageAlert)).announce)
        // Pulled open, it is being read already.
        assertEquals(false, stageOf(popUp(device).copy(alertOpened = true)).announce)
        // A pill or a card never is, even over the same content.
        for (presentation in listOf(IslandPresentation.COMPACT, IslandPresentation.EXPANDED)) {
            assertEquals(false, stageOf(Cases.snapshot(presentation, listOf(device.content))).announce)
        }
    }
}
