package dev.luinbytes.dynamicisland.ui.app

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import dev.luinbytes.dynamicisland.core.IslandLog
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSettingsStore
import dev.luinbytes.dynamicisland.sources.calendar.CalendarChoice
import dev.luinbytes.dynamicisland.sources.calendar.CalendarProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Android's prompt for the Calendar permission. A yes switches Next up on, because that is what
 * it is asked for; a no leaves it off and calls [onRefused]. Asked only from the Next up switch
 * and the Calendar line in Setup, never at setup.
 */
@Composable
internal fun rememberCalendarAsk(onRefused: () -> Unit): () -> Unit {
    val context = LocalContext.current.applicationContext
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        IslandLog.log("calendar", "calendar permission asked, granted=$granted")
        AppAccess.refresh(context)
        if (granted) IslandSettingsStore.update { it.copy(nextUp = true) } else onRefused()
    }
    return {
        try {
            ask.launch(Manifest.permission.READ_CALENDAR)
        } catch (_: RuntimeException) {
            onRefused()
        }
    }
}

/** What a refused permission means under its switch, which may be [on] from when it was still allowed. */
internal fun withoutPermission(on: Boolean): String = if (on) "this does not work" else "this stays off"

/**
 * The Next up switch, and under it a drop down of the calendars the calendar app shows. Every
 * calendar counts until the user turns it off here.
 */
@Composable
internal fun NextUpSection(settings: IslandSettings) {
    val actions = LocalAccessActions.current
    val context = LocalContext.current.applicationContext
    val permitted = AppAccess.state.calendar
    var refused by rememberSaveable { mutableStateOf(false) }
    val ask = rememberCalendarAsk(onRefused = { refused = true })
    SwitchRow(
        Setting.NEXT_UP.title,
        settings.nextUp,
        { wanted ->
            when {
                !wanted -> IslandSettingsStore.update { it.copy(nextUp = false) }
                permitted -> IslandSettingsStore.update { it.copy(nextUp = true) }
                // The switch moves only once Android has said yes.
                else -> ask()
            }
        },
        description = "Your next calendar event for the 15 minutes before it starts, with Join for a video call. " +
            "Needs the Calendar permission, used only for this.",
        footer = when {
            permitted -> null
            // Android shows the prompt no more once it was turned down: the Settings app is the way left.
            refused -> {
                { InlineNote("Calendar is not allowed, so ${withoutPermission(settings.nextUp)}. Allow it for Island in the Settings app", onClick = actions::openAppInfo) }
            }
            settings.nextUp -> {
                { InlineNote("Allow Calendar", onClick = ask) }
            }
            else -> null
        },
    )
    if (!settings.nextUp || !permitted) return
    val calendars by produceState<List<CalendarChoice>?>(initialValue = null, AppAccess.generation) {
        value = withContext(Dispatchers.IO) { CalendarProvider.calendars(context) }
    }
    val shown = calendars ?: return
    if (shown.isEmpty()) {
        InlineNote("No calendars on this phone yet. Events from a calendar you add will count.", Modifier.gutter())
        return
    }
    TickRow(
        Setting.CALENDARS.title,
        shown.map { calendar ->
            Tick(calendar.name, calendar.id !in settings.nextUpSkippedCalendars, calendar.account) { on ->
                IslandSettingsStore.update {
                    it.copy(
                        nextUpSkippedCalendars = if (on) it.nextUpSkippedCalendars - calendar.id else it.nextUpSkippedCalendars + calendar.id,
                    )
                }
            }
        },
    )
}
