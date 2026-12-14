package dev.luinbytes.dynamicisland.ui.scene

import android.os.SystemClock
import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandAction
import dev.luinbytes.dynamicisland.core.IslandActionRole
import dev.luinbytes.dynamicisland.core.IslandAlert
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandLifecycle
import dev.luinbytes.dynamicisland.core.IslandPalette
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandProgress
import dev.luinbytes.dynamicisland.core.IslandSelectionOrigin
import dev.luinbytes.dynamicisland.core.IslandSnapshot
import dev.luinbytes.dynamicisland.core.IslandSource
import dev.luinbytes.dynamicisland.core.IslandSourceKind
import dev.luinbytes.dynamicisland.core.IslandStateEngine
import dev.luinbytes.dynamicisland.core.IslandTemplate

/** The states the appearance preview can show. */
enum class SampleState(val label: String) {
    IDLE("Resting"),
    COMPACT_TIMER("Timer"),
    COMPACT_MEDIA("Music"),
    MULTIPLE("Several"),
    EXPANDED_MEDIA("Music card"),
    EXPANDED_TIMER("Timer card"),
    EXPANDED_CALL("Call card"),
    ALERT("Pop up"),
}

/**
 * Sample snapshots for the appearance preview, where the user tunes the Island without having to
 * start real music or a real call. Never published to the engine.
 */
object IslandSamples {
    fun timer(now: Long = SystemClock.elapsedRealtime()) = IslandContent(
        template = IslandTemplate.TIMER,
        icon = IslandIcon.Glyph(IslandGlyph.TIMER),
        accent = IslandPalette.TIMER,
        title = "Pasta",
        subtitle = "Running",
        accessory = IslandAccessory.Countdown(now + 8 * 60_000L + 42_000L),
        progress = IslandProgress.Timed(now - 96_000L, now + 8 * 60_000L + 42_000L),
        actions = listOf(
            IslandAction("pause", "Pause", IslandGlyph.PAUSE, IslandActionRole.PRIMARY),
            IslandAction("clear", "Cancel", IslandGlyph.CLOSE),
        ),
        canOpen = true,
    )

    fun media(now: Long = SystemClock.elapsedRealtime()) = IslandContent(
        template = IslandTemplate.MEDIA,
        icon = IslandIcon.Glyph(IslandGlyph.MUSIC),
        accent = IslandPalette.MEDIA,
        title = "Night Drive",
        subtitle = "The Lighthouse Keepers",
        appLabel = "Music",
        accessory = IslandAccessory.Waveform(animating = true),
        progress = IslandProgress.Playback(74_000L, 221_000L, 1f, now, seekable = true),
        actions = listOf(
            IslandAction("previous", "Previous", IslandGlyph.PREVIOUS),
            IslandAction("toggle", "Pause", IslandGlyph.PAUSE, IslandActionRole.PRIMARY),
            IslandAction("next", "Next", IslandGlyph.NEXT),
        ),
        canOpen = true,
    )

    fun call(now: Long = SystemClock.elapsedRealtime()) = IslandContent(
        template = IslandTemplate.CALL,
        icon = IslandIcon.Glyph(IslandGlyph.PHONE),
        accent = IslandPalette.CALL,
        title = "Sam Rivera",
        subtitle = "Mobile",
        appLabel = "Phone",
        accessory = IslandAccessory.Stopwatch(now - 83_000L),
        actions = listOf(IslandAction("hangup", "End", IslandGlyph.PHONE_END, IslandActionRole.DESTRUCTIVE)),
        canOpen = true,
    )

    fun download() = IslandContent(
        template = IslandTemplate.PROGRESS,
        icon = IslandIcon.Glyph(IslandGlyph.DOWNLOAD),
        accent = IslandPalette.INFO,
        title = "Holiday photos.zip",
        subtitle = "62% of 1.4 GB",
        appLabel = "Files",
        accessory = IslandAccessory.Ring(IslandProgress.Fraction(0.62f)),
        progress = IslandProgress.Fraction(0.62f),
    )

    fun chargingAlert() = IslandContent(
        template = IslandTemplate.STATUS,
        icon = IslandIcon.Glyph(IslandGlyph.BOLT),
        accent = IslandPalette.CHARGE,
        title = "Charging",
        accessory = IslandAccessory.Label("54%"),
    )

    fun snapshot(state: SampleState, now: Long = SystemClock.elapsedRealtime()): IslandSnapshot {
        val timer = source("sample:timer", IslandSourceKind.TIMER, timer(now))
        val media = source("sample:media", IslandSourceKind.MEDIA, media(now))
        val call = source("sample:call", IslandSourceKind.CALL, call(now))
        val download = source("sample:download", IslandSourceKind.PROGRESS, download())

        fun build(
            presentation: IslandPresentation,
            visible: List<IslandSource>,
            expanded: Boolean = false,
            alert: IslandAlert? = null,
        ) = IslandSnapshot(
            version = state.ordinal.toLong() + 1L,
            policyVersion = IslandStateEngine.POLICY_VERSION,
            sourcesById = visible.associateBy { it.id },
            visibleIds = visible.map { it.id },
            selectedId = visible.firstOrNull()?.id,
            selectionOrigin = IslandSelectionOrigin.AUTOMATIC,
            presentation = presentation,
            expandedSourceId = if (expanded) visible.firstOrNull()?.id else null,
            alert = alert,
            queuedCount = 0,
        )

        return when (state) {
            SampleState.IDLE -> build(IslandPresentation.IDLE, emptyList())
            SampleState.COMPACT_TIMER -> build(IslandPresentation.COMPACT, listOf(timer))
            SampleState.COMPACT_MEDIA -> build(IslandPresentation.COMPACT, listOf(media))
            SampleState.MULTIPLE -> build(IslandPresentation.MULTIPLE, listOf(media, timer, download))
            SampleState.EXPANDED_MEDIA -> build(IslandPresentation.EXPANDED, listOf(media), expanded = true)
            SampleState.EXPANDED_TIMER -> build(IslandPresentation.EXPANDED, listOf(timer), expanded = true)
            SampleState.EXPANDED_CALL -> build(IslandPresentation.EXPANDED, listOf(call), expanded = true)
            SampleState.ALERT -> build(
                IslandPresentation.ALERT,
                listOf(media),
                alert = IslandAlert("sample:alert", chargingAlert()),
            )
        }
    }

    private fun source(id: String, kind: IslandSourceKind, content: IslandContent) = IslandSource(
        id = id,
        kind = kind,
        lifecycle = IslandLifecycle.ACTIVE,
        revision = 1L,
        publisherId = "dev.luinbytes.dynamicisland.sample",
        startedAtMillis = 0L,
        updatedAtMillis = 0L,
        content = content,
    )
}
