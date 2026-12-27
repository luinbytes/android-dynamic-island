package dev.luinbytes.dynamicisland.ui.app

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import dev.luinbytes.dynamicisland.R
import dev.luinbytes.dynamicisland.core.IslandSettingsStore
import dev.luinbytes.dynamicisland.geometry.DisplayProbe
import dev.luinbytes.dynamicisland.geometry.DisplaySpec
import kotlinx.coroutines.launch

enum class Tab(val label: String, @param:DrawableRes val icon: Int) {
    HOME("Home", R.drawable.ic_nav_home),
    SETTINGS("Settings", R.drawable.ic_nav_settings),
    SETUP("Setup", R.drawable.ic_nav_setup),
}

/** This phone's display, re-read when it rotates, folds or changes resolution. */
@Composable
fun rememberThisDisplay(): DisplaySpec {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val window = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current.density
    return remember(configuration, window) {
        try {
            DisplayProbe.read(context).copy(name = "This phone")
        } catch (_: RuntimeException) {
            // A phone that refuses to describe its display still gets a centred Island.
            DisplaySpec(window.width.coerceAtLeast(1), window.height.coerceAtLeast(1), density, name = "This phone")
        }
    }
}

@Composable
fun IslandApp() {
    IslandTheme {
        val context = LocalContext.current
        val snackbar = remember { SnackbarHostState() }
        val scope = rememberCoroutineScope()
        val notify = remember<(String) -> Unit> {
            { message ->
                scope.launch {
                    snackbar.currentSnackbarData?.dismiss()
                    snackbar.showSnackbar(message)
                }
            }
        }
        val keepRunningWaits = rememberSaveable { mutableStateOf(false) }
        // The actions come before the launcher, so an answer that was waiting for a recreated
        // activity, and is handed over the moment the launcher registers, always finds them.
        val actions = remember { AccessActions(context, notify, keepRunningWaits) }
        val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            actions.onNotificationPermissionResult(granted)
        }
        actions.requestNotificationPermission = {
            try {
                permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                true
            } catch (_: RuntimeException) {
                notify("Could not ask for notifications. Allow them for Island in the Settings app.")
                false
            }
        }

        val onboarding = !IslandSettingsStore.settings.onboardingDone
        CompositionLocalProvider(LocalAccessActions provides actions, LocalNotify provides notify) {
            Box(Modifier.fillMaxSize().background(Ink.Black)) {
                if (onboarding) {
                    Onboarding()
                } else {
                    MainScreens()
                }
                SnackbarHost(
                    hostState = snackbar,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(bottom = if (onboarding) 96.dp else 84.dp),
                ) { data ->
                    Snackbar(
                        snackbarData = data,
                        shape = CircleShape,
                        containerColor = Ink.Text,
                        contentColor = Ink.Black,
                    )
                }
            }
        }
    }
}

@Composable
private fun MainScreens() {
    var tab by rememberSaveable { mutableStateOf(Tab.HOME) }
    // The page that is open over the Settings or the Setup tab, whichever it was opened from.
    var page by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    val stateHolder = rememberSaveableStateHolder()
    val show = { nextTab: Tab, nextPage: SettingsPage? ->
        tab = nextTab
        page = nextPage
    }
    BackHandler(enabled = tab != Tab.HOME) { if (page != null) page = null else tab = Tab.HOME }

    Box(Modifier.fillMaxSize()) {
        AnimatedContent(
            targetState = tab to page,
            transitionSpec = { fadeIn(tween(180, delayMillis = 60)) togetherWith fadeOut(tween(90)) },
            label = "screen",
        ) { (currentTab, currentPage) ->
            stateHolder.SaveableStateProvider(currentPage?.name ?: currentTab.label) {
                when {
                    currentPage != null -> SettingsPageScreen(currentPage, onBack = { page = null }, onOpenSetup = { show(Tab.SETUP, null) })
                    currentTab == Tab.HOME -> HomeScreen()
                    currentTab == Tab.SETTINGS -> SettingsScreen(onOpen = { found -> show(if (found == null) Tab.SETUP else Tab.SETTINGS, found) })
                    else -> SetupScreen(onOpen = { page = it })
                }
            }
        }
        // Lists run under the floating navigation; this keeps what is behind it from fighting it.
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(132.dp)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Ink.Black))),
        )
        NavPill(tab, onSelect = { show(it, null) }, modifier = Modifier.align(Alignment.BottomCenter))
    }
}

/** Navigation shaped like the thing the app is about: a black pill whose current item opens up. */
@Composable
private fun NavPill(current: Tab, onSelect: (Tab) -> Unit, modifier: Modifier = Modifier) {
    val select by rememberUpdatedState(onSelect)
    // The bar must stay one line at any font size, so its label stops growing past a modest scale.
    val labelSize = cappedSp(15f)
    Row(
        modifier
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
            .padding(bottom = 14.dp)
            .clip(CircleShape)
            .background(Ink.Surface)
            .border(1.dp, Ink.Line, CircleShape)
            .padding(6.dp)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (tab in Tab.entries) {
            val selected = tab == current
            val fill by animateColorAsState(if (selected) Ink.Text else Color.Transparent, label = "nav fill")
            val tint by animateColorAsState(if (selected) Ink.Black else Ink.Muted, label = "nav tint")
            Row(
                Modifier
                    .clip(CircleShape)
                    .background(fill)
                    .selectable(selected = selected, role = Role.Tab) { select(tab) }
                    .clearAndSetSemantics { contentDescription = tab.label }
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(tab.icon), contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
                AnimatedVisibility(
                    visible = selected,
                    enter = expandHorizontally(tween(220)) + fadeIn(tween(220)),
                    exit = shrinkHorizontally(tween(160)) + fadeOut(tween(90)),
                ) {
                    Text(
                        tab.label,
                        style = Type.Label.copy(fontSize = labelSize),
                        color = Ink.Black,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(start = 8.dp, end = 4.dp),
                    )
                }
            }
        }
    }
}
