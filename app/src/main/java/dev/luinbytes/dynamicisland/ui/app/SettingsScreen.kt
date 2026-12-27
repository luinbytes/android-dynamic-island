package dev.luinbytes.dynamicisland.ui.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import dev.luinbytes.dynamicisland.R
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSettingsStore

/**
 * Every page of settings in one list, and a search over all of them.
 *
 * @param onOpen opens a page, or the Setup tab for null
 */
@Composable
fun SettingsScreen(onOpen: (SettingsPage?) -> Unit) {
    val settings = IslandSettingsStore.settings
    var query by rememberSaveable { mutableStateOf("") }
    val searching = query.isNotBlank()
    BackHandler(enabled = query.isNotEmpty()) { query = "" }
    ScreenList {
        item(key = "title") {
            ScreenTitle("Settings")
            SearchField(query, onChange = { query = it })
        }
        if (searching) {
            val found = findSettings(query, settings)
            if (found.isEmpty()) {
                item(key = "nothing") {
                    Text("No setting by that name.", style = Type.Body, color = Ink.Muted, modifier = Modifier.gutter().padding(top = 20.dp))
                }
            }
            items(found, key = { it.name }) { setting ->
                ListRow(setting.title, setting.where, onClick = { onOpen(setting.page) })
            }
        } else {
            for (group in listOf(PageGroup.PILL, PageGroup.SHOWS)) {
                item(key = group.name) {
                    SectionTitle(group.title, topGap = 24.dp)
                    PageRows(group, settings, onOpen)
                }
            }
        }
    }
}

/** The pages of [group], each with how it is set now. */
@Composable
internal fun PageRows(group: PageGroup, settings: IslandSettings, onOpen: (SettingsPage) -> Unit) {
    for (page in SettingsPage.entries) {
        if (page.group == group) ListRow(page.title, page.summary(settings), onClick = { onOpen(page) }, icon = page.icon)
    }
}

/** One page of settings. */
@Composable
fun SettingsPageScreen(page: SettingsPage, onBack: () -> Unit, onOpenSetup: () -> Unit) {
    val settings = IslandSettingsStore.settings
    val header: @Composable () -> Unit = { PageHeader(page.title, onBack) }
    when (page) {
        SettingsPage.POSITION -> PreviewedPage(settings, header) { here, shown -> PositionRows(settings, here, shown) }
        SettingsPage.COLOUR -> PreviewedPage(settings, header) { _, _ -> ColourRows(settings) }
        SettingsPage.APPS -> AppsPage(settings, header)
        SettingsPage.DIAGNOSTICS -> DiagnosticsPage(settings, header)
        else -> ScreenList {
            item(key = "header") { header() }
            item(key = "rows") {
                when (page) {
                    SettingsPage.STATUS_BAR -> StatusBarSection(settings)
                    SettingsPage.TOUCH -> TouchRows(settings)
                    SettingsPage.VISIBILITY -> VisibilityRows(settings, onOpenSetup)
                    SettingsPage.MUSIC -> MusicRows(settings)
                    SettingsPage.MESSAGES -> MessageRows(settings)
                    SettingsPage.LIVE -> LiveRows(settings)
                    SettingsPage.PHONE -> PhoneRows(settings)
                    SettingsPage.CALENDAR -> NextUpSection(settings)
                    SettingsPage.ABOUT -> AboutRows()
                    SettingsPage.POSITION, SettingsPage.COLOUR, SettingsPage.APPS, SettingsPage.DIAGNOSTICS -> Unit
                }
            }
        }
    }
}

@Composable
private fun PageHeader(title: String, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = Gutter - 14.dp, end = Gutter, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconAction(R.drawable.ic_arrow_back, "Back", onClick = onBack)
        Text(title, style = Type.Section, color = Ink.Text, modifier = Modifier.padding(start = 6.dp).semantics { heading() })
    }
}

@Composable
private fun ListRow(title: String, detail: String, onClick: () -> Unit, icon: Int? = null) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 64.dp)
            .padding(horizontal = Gutter, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Box(Modifier.size(40.dp).background(Ink.Raised, RoundedCornerShape(13.dp)), contentAlignment = Alignment.Center) {
                Icon(painterResource(icon), contentDescription = null, tint = Ink.Tide, modifier = Modifier.size(22.dp))
            }
        }
        Column(Modifier.weight(1f).padding(start = if (icon != null) 14.dp else 0.dp, end = 12.dp)) {
            Text(title, style = Type.Row, color = Ink.Text)
            Text(detail, style = Type.Small, color = Ink.Muted)
        }
        Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null, tint = Ink.Muted, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun SearchField(query: String, onChange: (String) -> Unit) {
    val focus = LocalFocusManager.current
    BasicTextField(
        value = query,
        onValueChange = onChange,
        modifier = Modifier.fillMaxWidth().gutter().semantics { contentDescription = "Search settings" },
        textStyle = Type.Body.copy(color = Ink.Text),
        singleLine = true,
        cursorBrush = SolidColor(Ink.Tide),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
    ) { field ->
        Row(
            Modifier.fillMaxWidth().background(Ink.Surface, CircleShape).border(1.dp, Ink.Line, CircleShape).heightIn(min = 52.dp).padding(start = 18.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.ic_search), contentDescription = null, tint = Ink.Muted, modifier = Modifier.size(20.dp))
            Box(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                if (query.isEmpty()) Text("Search settings", style = Type.Body, color = Ink.Muted)
                field()
            }
            if (query.isNotEmpty()) IconAction(R.drawable.ic_close, "Clear search", onClick = { onChange("") }, tint = Ink.Muted)
        }
    }
}
