package com.firesahc.xposed.godmodepro.manager

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.firesahc.xposed.godmodepro.R
import com.firesahc.xposed.godmodepro.rule.Rule
import com.firesahc.xposed.godmodepro.storage.RuleManager.Entry

private enum class Page(val title: Int) {
    HOME(R.string.app_name), SETTINGS(R.string.settings), LOGS(R.string.diagnostic_logs), GUIDE(R.string.guide),
    ABOUT(R.string.about), RULES(R.string.app_rules), DETAILS(R.string.rule_details)
}

@Composable
fun ManagerScreen(activity: MainActivity, model: ManagerModel) {
    val background = colorResource(R.color.manager_background)
    val accent = colorResource(R.color.manager_accent)
    val colors = if (isSystemInDarkTheme()) darkColors() else lightColors(onSurface = Color(0xff212121))
    MaterialTheme(colors.copy(background = background, surface = background, primary = accent, secondary = accent, secondaryVariant = accent)) {
        Surface(Modifier.fillMaxSize()) {
            Content(activity, model)
        }
    }
}

@Composable
private fun Content(activity: MainActivity, model: ManagerModel) {
    var page by rememberSaveable { mutableStateOf(Page.HOME) }
    var pkg by rememberSaveable { mutableStateOf("") }
    var id by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf<String?>(null) }
    var detailOrigin by rememberSaveable { mutableStateOf(Page.HOME) }
    val albumScrolls = rememberSaveableStateHolder()
    val homeScroll = rememberLazyListState()
    val ruleScroll = rememberLazyListState()
    val app = model.apps?.find { it.pkg == pkg }
    val entry = app?.entries?.find { it.rule().id() == id }
    fun back() {
        when {
            page == Page.DETAILS -> page = detailOrigin
            page == Page.LOGS -> page = Page.SETTINGS
            page != Page.HOME -> page = Page.HOME
            else -> query = null
        }
    }
    BackHandler(page != Page.HOME || query != null) { back() }
    LaunchedEffect(page, app, entry, model.apps) {
        if (model.apps != null && !model.failed) {
            if (page == Page.DETAILS && entry == null) page = detailOrigin
            if (page == Page.RULES && app == null) page = Page.HOME
        }
    }
    LaunchedEffect(model.notice) {
        if (model.notice != 0) {
            Toast.makeText(activity, model.notice, Toast.LENGTH_LONG).show()
            model.notice = 0
        }
    }
    Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) {
        val home = page == Page.HOME
        val search = home && query != null
        TopAppBar(
            title = {
                if (search) {
                    val focus = remember { FocusRequester() }
                    androidx.compose.foundation.text.BasicTextField(
                        query.orEmpty(), { query = it }, Modifier.fillMaxWidth().focusRequester(focus),
                        singleLine = true, textStyle = MaterialTheme.typography.body1.copy(color = MaterialTheme.colors.onSurface),
                        cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colors.primary),
                        decorationBox = { field ->
                            if (query.isNullOrEmpty()) Summary(stringResource(R.string.search_apps))
                            field()
                        })
                    LaunchedEffect(Unit) { focus.requestFocus() }
                } else Text(if (page == Page.RULES && app != null) app.label else stringResource(page.title),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            },
            navigationIcon = {
                if (home && !search) Icon(painterResource(R.drawable.ic_angel_small), null,
                    Modifier.padding(start = 12.dp).size(24.dp))
                else IconButton(onClick = ::back) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                }
            },
            actions = {
                if (home && !search) {
                    IconButton(onClick = { query = "" }) {
                        Icon(Icons.Default.Search, stringResource(R.string.search_apps))
                    }
                    IconButton(onClick = { page = Page.SETTINGS }) {
                        Icon(Icons.Default.Settings, stringResource(R.string.settings))
                    }
                }
            },
            backgroundColor = MaterialTheme.colors.surface, contentColor = MaterialTheme.colors.onSurface,
            elevation = 2.dp
        )
        if (home || page == Page.RULES || page == Page.DETAILS) {
            if (model.failed) Preference(stringResource(R.string.rule_read_error), onClick = model::reload)
            else if (model.apps == null || model.saving) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        when (page) {
            Page.SETTINGS -> SettingsContent(activity, activity.shortcut,
                activity.overlay, activity.notificationsAllowed) { page = Page.LOGS }
            Page.LOGS -> DiagnosticsScreen(model.apps.orEmpty())
            Page.GUIDE -> GuideContent()
            Page.ABOUT -> AboutContent()
            Page.HOME -> LazyColumn(state = homeScroll) {
                if (!search) {
                    item {
                        Section(stringResource(R.string.general))
                        val summary = when {
                            !activity.editingEnabled -> R.string.master_off
                            !activity.overlay -> R.string.master_overlay
                            activity.notificationsAllowed && activity.shortcut -> R.string.master_shortcut
                            else -> R.string.master_tile
                        }
                        Toggle(stringResource(R.string.master), activity.editingEnabled,
                            summary = stringResource(summary), onChange = activity::updateEditorPermission)
                        Preference(stringResource(R.string.guide)) { page = Page.GUIDE }
                        Preference(stringResource(R.string.about)) { page = Page.ABOUT }
                        Divider()
                    }
                }
                item { Section(stringResource(R.string.app_rules)) }
                if (!model.failed) model.apps?.let { apps ->
                    val filter = query.orEmpty().trim()
                    val results = apps.filter { it.label.contains(filter, true) || it.pkg.contains(filter, true) }
                    if (results.isEmpty()) item {
                        if (search) Preference(stringResource(R.string.no_match))
                        else Preference(stringResource(R.string.no_rules), stringResource(R.string.no_rules_hint))
                    }
                    items(results, key = { it.pkg }) { group ->
                        albumScrolls.SaveableStateProvider(group.pkg) {
                            AppRuleAlbum(group, model, onOpenApp = {
                                id = ""
                                pkg = group.pkg
                                page = Page.RULES
                            }, onOpenRule = { ruleId ->
                                pkg = group.pkg
                                id = ruleId
                                detailOrigin = Page.HOME
                                page = Page.DETAILS
                            })
                        }
                    }
                }
            }
            Page.RULES -> if (!model.failed && app != null) {
                LaunchedEffect(pkg) { if (id.isEmpty()) ruleScroll.scrollToItem(0) }
                LazyColumn(state = ruleScroll) {
                    item { Section(pkg) }
                    app.windows.forEach { group ->
                        item { WindowHeader(group) }
                        items(group.entries, key = { it.rule().id() }) { row ->
                            Row(Modifier.fillMaxWidth().clickable {
                                id = row.rule().id()
                                detailOrigin = Page.RULES
                                page = Page.DETAILS
                            }.padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                rememberRuleThumbnail(row)?.let { image ->
                                    Image(image, null, Modifier.padding(start = 16.dp).size(52.dp))
                                }
                                Box(Modifier.weight(1f)) { Preference(row.rule().label(), row.rule().operationLabel()) }
                                Switch(row.enabled(), { model.change(row, it) }, enabled = !model.saving)
                            }
                        }
                    }
                }
            }
            Page.DETAILS -> if (!model.failed && entry != null) Details(entry, model)
        }
    }
}

@Composable
internal fun kind(entry: Entry) = windowKind(entry.rule().window())

@Composable
private fun windowKind(window: Rule.WindowSelector) = stringResource(when (window.kind()) {
    Rule.Kind.DIALOG -> R.string.dialog_kind
    Rule.Kind.POPUP -> R.string.popup_kind
    else -> R.string.page_kind
})

@Composable
private fun WindowHeader(group: WindowGroup) {
    val window = group.window
    Divider()
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colors.primary.copy(alpha = 0.06f))
        .padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val host = window.host().substringAfter('/').removePrefix(window.host().substringBefore('/') + ".")
            Text(stringResource(R.string.rule_window_heading, windowKind(window), host),
                Modifier.weight(1f).padding(end = 8.dp), color = MaterialTheme.colors.primary,
                style = MaterialTheme.typography.subtitle2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Summary(stringResource(R.string.rule_enabled_count, group.enabledCount, group.entries.size))
        }
        window.owner()?.let { WindowSummary(it) }
        window.title()?.let { WindowSummary(stringResource(R.string.rule_window_title, it.value())) }
        window.contains()?.let { marker ->
            WindowSummary(stringResource(R.string.rule_window_marker, marker.self().summary()))
            marker.descendant()?.let {
                WindowSummary(stringResource(R.string.condition_label,
                    stringResource(R.string.window_marker_descendant), it.summary()))
            }
        }
    }
}

private fun Rule.ElementSelector.summary() = listOfNotNull(
    text()?.value(), description()?.value(), resource(), viewClass()?.substringAfterLast('.'),
    parentClass(), path()?.joinToString(" / ")
).joinToString(" · ")

@Composable
private fun WindowSummary(text: String) {
    Text(text, style = MaterialTheme.typography.body2, color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f),
        maxLines = 2, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun Details(entry: Entry, model: ManagerModel) {
    val rule = entry.rule()
    val window = rule.window()
    var confirm by rememberSaveable(rule.id()) { mutableStateOf(false) }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        RuleScreenshot(entry)
        Preference(rule.label(), rule.packageName())
        Toggle(stringResource(R.string.rule_enabled), entry.enabled(), !model.saving) { model.change(entry, it) }
        Preference(stringResource(R.string.effect), rule.operationLabel())
        if (rule is Rule.ElementRule) {
            val op = rule.operation()
            if (op is Rule.Modify) {
                op.width()?.let { Preference(stringResource(R.string.op_width), it.toString()) }
                op.height()?.let { Preference(stringResource(R.string.op_height), it.toString()) }
                op.alpha()?.let {
                    val percent = it.toString().toBigDecimal().movePointRight(2).stripTrailingZeros().toPlainString()
                    Preference(stringResource(R.string.op_alpha), "$percent%")
                }
                op.textSize()?.let { Preference(stringResource(R.string.op_size), it.toString()) }
                op.text()?.let { Preference(stringResource(if (it.isEmpty()) R.string.op_clear else R.string.element_text), it) }
                op.image()?.let { ReplacementThumbnail(it) }
            }
        }
        Divider()
        Section(stringResource(R.string.rule_window_conditions))
        Preference(stringResource(R.string.window_type), kind(entry))
        Preference(stringResource(R.string.host_page), window.host().substringAfter('/'))
        window.owner()?.let { Preference(stringResource(R.string.owner_class), it) }
        window.title()?.let { Condition(R.string.title_match, it) }
        window.detail()?.let { Condition(R.string.detail_match, it) }
        window.contains()?.let {
            Preference(stringResource(R.string.window_marker))
            ElementConditions(it.self())
            it.descendant()?.let { child ->
                Preference(stringResource(R.string.window_marker_descendant))
                ElementConditions(child, R.string.editor_descendant_path)
            }
        }
        if (rule is Rule.ElementRule) {
            Divider()
            val item = rule.item()
            if (item == null) {
                Section(stringResource(R.string.unique_element))
            } else {
                Section(stringResource(R.string.item_container))
                ElementConditions(item.container())
                item.rootClass()?.let { Preference(stringResource(R.string.item_root_class), it) }
                item.viewType()?.let { Preference(stringResource(R.string.item_type), it.toString()) }
                val target = if (rule.target() == Rule.Target.ITEM_ROOT) R.string.feed_card else R.string.feed_element
                Preference(stringResource(R.string.feed_operation_target), stringResource(target))
                Section(stringResource(R.string.feed_anchor))
            }
            ElementConditions(rule.conditions().self(), if (item != null) R.string.relative_path else R.string.absolute_path)
            rule.conditions().descendant()?.let {
                Section(stringResource(R.string.editor_descendant))
                ElementConditions(it, R.string.editor_descendant_path)
            }
        }
        Divider()
        TextButton(onClick = { confirm = true }, enabled = !model.saving, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.delete_rule), color = MaterialTheme.colors.error)
        }
    }
    if (confirm) DeleteRuleDialog(entry, model) { confirm = false }
}

@Composable
private fun ElementConditions(selector: Rule.ElementSelector, pathLabel: Int = R.string.absolute_path) {
    selector.viewClass()?.let { Preference(stringResource(R.string.element_type), it) }
    selector.resource()?.let { Preference(stringResource(R.string.resource_name), it) }
    selector.text()?.let { Condition(R.string.element_text, it) }
    selector.description()?.let { Condition(R.string.element_description, it) }
    selector.parentClass()?.let { Preference(stringResource(R.string.parent_type), it) }
    selector.path()?.let {
        Preference(stringResource(pathLabel), it.joinToString(" / "))
    }
}

@Composable
private fun Condition(label: Int, condition: Rule.TextCondition) {
    val mode = when (condition.mode()) {
        Rule.Mode.EXACT -> R.string.mode_exact
        Rule.Mode.CONTAINS -> R.string.mode_contains
        Rule.Mode.PREFIX -> R.string.mode_prefix
        Rule.Mode.SUFFIX -> R.string.mode_suffix
    }
    Preference(stringResource(R.string.condition_label, stringResource(label), stringResource(mode)), condition.value())
}

@Composable
internal fun DeleteRuleDialog(entry: Entry, model: ManagerModel, dismiss: () -> Unit) {
    AlertDialog(onDismissRequest = dismiss,
        text = { Text(stringResource(R.string.delete_prompt, entry.rule().label())) },
        confirmButton = {
            TextButton(enabled = !model.saving && !model.failed,
                onClick = { dismiss(); model.change(entry, null) }) {
                Text(stringResource(R.string.delete_rule), color = MaterialTheme.colors.error)
            }
        }, dismissButton = {
            TextButton(onClick = dismiss) { Text(stringResource(R.string.cancel)) }
        })
}
