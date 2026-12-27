package dev.luinbytes.dynamicisland.ui.app

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.luinbytes.dynamicisland.R
import dev.luinbytes.dynamicisland.core.IslandLayer
import dev.luinbytes.dynamicisland.core.IslandSettingsStore
import dev.luinbytes.dynamicisland.core.IslandStateEngine
import dev.luinbytes.dynamicisland.ui.scene.IslandSamples
import dev.luinbytes.dynamicisland.ui.scene.SampleState
import kotlinx.coroutines.delay

private const val PAGE_COUNT = 5
private const val PAGE_WELCOME = 0
private const val PAGE_LAYER = 1
private const val PAGE_GRANT = 2
private const val PAGE_NOTIFICATIONS = 3
private const val PAGE_DONE = 4

/** The order the welcome preview plays: each compact state, then the card it opens into. */
private val Tour = listOf(
    SampleState.COMPACT_TIMER,
    SampleState.EXPANDED_TIMER,
    SampleState.COMPACT_MEDIA,
    SampleState.EXPANDED_MEDIA,
    SampleState.MULTIPLE,
    SampleState.ALERT,
    SampleState.EXPANDED_CALL,
    SampleState.IDLE,
)

@Composable
fun Onboarding() {
    var page by rememberSaveable { mutableIntStateOf(PAGE_WELCOME) }
    val settings = IslandSettingsStore.settings
    val access = AppAccess.state
    val actions = LocalAccessActions.current
    val layerGranted = access.layerGranted(settings.layer)

    fun finish() {
        // Always on after setup, including after Skip. Without the permission the home screen
        // says what is missing, and the Island appears the moment it is granted.
        IslandSettingsStore.update { it.copy(onboardingDone = true, enabled = true) }
    }
    BackHandler(enabled = page > PAGE_WELCOME) { page-- }

    Box(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(Modifier.widthIn(max = 560.dp).fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp).heightIn(min = 56.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (page > PAGE_WELCOME) {
                    IconAction(R.drawable.ic_arrow_back, "Back", onClick = { page-- })
                } else {
                    Box(Modifier.size(48.dp))
                }
                StepMarks(page, Modifier.weight(1f))
                ActionButton("Skip", onClick = ::finish, kind = ButtonKind.QUIET)
            }

            AnimatedContent(
                targetState = page,
                transitionSpec = { fadeIn(tween(220, delayMillis = 80)) togetherWith fadeOut(tween(100)) },
                modifier = Modifier.weight(1f),
                label = "onboarding page",
            ) { current ->
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
                    when (current) {
                        PAGE_WELCOME -> WelcomePage()
                        PAGE_LAYER -> LayerPage()
                        PAGE_GRANT -> GrantPage(settings.layer, layerGranted)
                        PAGE_NOTIFICATIONS -> NotificationsPage(access.listener)
                        else -> DonePage(settings.layer, layerGranted, access.listener)
                    }
                }
            }

            Column(
                Modifier.fillMaxWidth().gutter().padding(top = 8.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                when (page) {
                    PAGE_WELCOME -> ActionButton("Get started", onClick = { page = PAGE_LAYER }, modifier = Modifier.fillMaxWidth())
                    PAGE_LAYER -> ActionButton("Continue", onClick = { page = PAGE_GRANT }, modifier = Modifier.fillMaxWidth())
                    PAGE_GRANT -> if (layerGranted) {
                        ActionButton("Continue", onClick = { page = PAGE_NOTIFICATIONS }, modifier = Modifier.fillMaxWidth())
                    } else {
                        ActionButton("Open Settings", onClick = { actions.openLayer(settings.layer) }, modifier = Modifier.fillMaxWidth())
                        ActionButton("Not now", onClick = { page = PAGE_NOTIFICATIONS }, modifier = Modifier.fillMaxWidth(), kind = ButtonKind.QUIET)
                    }
                    PAGE_NOTIFICATIONS -> if (access.listener) {
                        ActionButton("Continue", onClick = { page = PAGE_DONE }, modifier = Modifier.fillMaxWidth())
                    } else {
                        ActionButton("Open Settings", onClick = actions::openListener, modifier = Modifier.fillMaxWidth())
                        ActionButton("Not now", onClick = { page = PAGE_DONE }, modifier = Modifier.fillMaxWidth(), kind = ButtonKind.QUIET)
                    }
                    else -> ActionButton(
                        if (layerGranted) "Turn Island on" else "Finish",
                        onClick = ::finish,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun StepMarks(page: Int, modifier: Modifier = Modifier) {
    Row(
        modifier.clearAndSetSemantics { contentDescription = "Step ${page + 1} of $PAGE_COUNT" },
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(PAGE_COUNT) { index ->
            Box(
                Modifier
                    .height(6.dp)
                    .width(if (index == page) 22.dp else 6.dp)
                    .background(if (index <= page) Ink.Text else Ink.Line, CircleShape),
            )
        }
    }
}

@Composable
private fun PageText(title: String, vararg paragraphs: String) {
    Column(Modifier.fillMaxWidth().gutter().padding(top = 28.dp)) {
        Text(title, style = Type.Headline, color = Ink.Text, modifier = Modifier.semantics { heading() })
        for (paragraph in paragraphs) {
            Text(paragraph, style = Type.Body, color = Ink.Muted, modifier = Modifier.padding(top = 12.dp))
        }
    }
}

@Composable
private fun WelcomePage() {
    val display = rememberThisDisplay()
    var step by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(2_600L)
            step = (step + 1) % Tour.size
        }
    }
    val snapshot = remember(step) { IslandSamples.snapshot(Tour[step]) }
    Gap(8.dp)
    PhonePreview(display, snapshot, IslandSettingsStore.settings, Modifier.gutter())
    PageText(
        "Your camera cutout, put to work",
        "Island wraps the camera at the top of your screen and shows what is happening right now: " +
            "timers, music, calls, directions, downloads and more.",
        "It shapes itself around any punch hole, pill or notch, and works on phones with no cutout at all.",
    )
}

@Composable
private fun LayerPage() {
    val settings = IslandSettingsStore.settings
    PageText(
        "Choose how Island is drawn",
        "Android offers two ways to draw on top of other apps. You can switch at any time in Setup.",
    )
    LayerChoice(
        selected = settings.layer,
        onSelect = { layer -> IslandSettingsStore.update { it.copy(layer = layer) } },
        modifier = Modifier.gutter().padding(top = 20.dp),
    )
}

@Composable
private fun GrantStatus(granted: Boolean, on: String, off: String) {
    Row(Modifier.fillMaxWidth().gutter().padding(top = 24.dp), verticalAlignment = Alignment.CenterVertically) {
        if (granted) {
            Icon(painterResource(R.drawable.ic_check), contentDescription = null, tint = Ink.Good, modifier = Modifier.size(22.dp))
        } else {
            StatusDot(Ink.Warn, Modifier.padding(horizontal = 7.dp))
        }
        Text(if (granted) on else off, style = Type.Row, color = if (granted) Ink.Good else Ink.Text, modifier = Modifier.padding(start = 10.dp))
    }
}

@Composable
private fun GrantPage(layer: IslandLayer, granted: Boolean) {
    when (layer) {
        IslandLayer.OVERLAY -> PageText(
            "Let Island display over other apps",
            "Android asks for this before any app can draw on top of others.",
            "In Settings, find Island in the list and turn it on, then come back here.",
        )
        IslandLayer.ACCESSIBILITY -> PageText(
            "Turn on the Island system layer",
            "In Accessibility settings, open Island system layer and turn it on, then come back here.",
            "Island uses this service to place its window above the status bar and on the lock screen, and to see " +
                "which windows are open, so it can step aside for Android's notification shade. " +
                "It does not read what is on your screen or what you type, and collects nothing.",
            "Android shows the same warning for every accessibility service, whatever it does.",
        )
    }
    GrantStatus(granted, on = "Allowed. You are good to go.", off = "Not allowed yet")
    val stuck = AppAccess.stuck
    if (!granted && stuck != null && stuck.forLayer(layer)) {
        RestrictedHint(Modifier.gutter().padding(top = 20.dp))
    }
}

@Composable
private fun NotificationsPage(granted: Boolean) {
    PageText(
        "Let Island see your notifications",
        "This is what powers music controls, calls, live activities such as directions and deliveries, " +
            "and pop ups for new messages.",
        "Island keeps what it shows in memory only while it is on screen, and never sends it anywhere.",
        "This is optional. Phone status such as charging and the torch works without it.",
    )
    GrantStatus(granted, on = "Notification access is on", off = "Notification access is off")
    if (!granted && AppAccess.stuck == SpecialAccess.LISTENER) {
        RestrictedHint(Modifier.gutter().padding(top = 20.dp))
    }
}

@Composable
private fun DonePage(layer: IslandLayer, layerGranted: Boolean, listener: Boolean) {
    val display = rememberThisDisplay()
    Gap(8.dp)
    PhonePreview(display, IslandStateEngine.snapshot, IslandSettingsStore.settings, Modifier.gutter(), interactive = true)
    if (layerGranted) {
        PageText(
            "Island is ready",
            "Turn it on, then play some music or start a timer in your clock app to see it appear around your camera.",
            if (listener) {
                "Everything is set up."
            } else {
                "Notification access is off, so music, calls and pop ups stay hidden for now. You can allow it later in Setup."
            },
        )
    } else {
        PageText(
            "Almost there",
            "${layerName(layer)} is not allowed yet, so Island stays off for now.",
            "Finish here and allow it in Setup whenever you are ready.",
        )
    }
}
