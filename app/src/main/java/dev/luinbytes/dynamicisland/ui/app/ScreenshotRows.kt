package dev.luinbytes.dynamicisland.ui.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import dev.luinbytes.dynamicisland.core.IslandLog
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSettingsStore
import dev.luinbytes.dynamicisland.sources.ScreenshotSource

/**
 * Android's prompt for seeing the phone's photos. A yes switches the screenshot shelf on,
 * because that is what it is asked for; a no leaves it off and calls [onRefused]. Asked only
 * from the shelf's switch and the Photos line in Setup, never at setup.
 */
@Composable
internal fun rememberPhotosAsk(onRefused: () -> Unit): () -> Unit {
    val context = LocalContext.current.applicationContext
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        IslandLog.log("screenshot", "photos permission asked, granted=$granted")
        AppAccess.refresh(context)
        if (granted) IslandSettingsStore.update { it.copy(screenshotShelf = true) } else onRefused()
    }
    return {
        try {
            ask.launch(ScreenshotSource.permission)
        } catch (_: RuntimeException) {
            onRefused()
        }
    }
}

/**
 * The screenshot shelf's switch. It moves only once Android has allowed the photos, and stays
 * off when the answer is no. Not shown before Android 10, where the shelf does not work.
 */
@Composable
internal fun ScreenshotShelfRow(settings: IslandSettings) {
    if (!ScreenshotSource.supported) return
    val actions = LocalAccessActions.current
    val permitted = AppAccess.state.photos
    var refused by rememberSaveable { mutableStateOf(false) }
    val ask = rememberPhotosAsk(onRefused = { refused = true })
    SwitchRow(
        Setting.SCREENSHOTS.title,
        settings.screenshotShelf,
        { wanted ->
            when {
                !wanted -> {
                    refused = false
                    IslandSettingsStore.update { it.copy(screenshotShelf = false) }
                }
                permitted -> IslandSettingsStore.update { it.copy(screenshotShelf = true) }
                else -> ask()
            }
        },
        description = "A small preview of a screenshot you just took, with Share, Edit and Delete. " +
            "Needs to see your photos, used only for this.",
        footer = when {
            permitted -> null
            // Android shows the prompt no more once it was turned down: the Settings app is the way left.
            refused -> {
                { InlineNote("Photos are not allowed, so ${withoutPermission(settings.screenshotShelf)}. Allow all photos for Island in the Settings app", onClick = actions::openAppInfo) }
            }
            settings.screenshotShelf -> {
                { InlineNote("Allow photos", onClick = ask) }
            }
            else -> null
        },
    )
}
