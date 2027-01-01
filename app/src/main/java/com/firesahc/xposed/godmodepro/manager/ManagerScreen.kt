package com.firesahc.xposed.godmodepro.manager

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.res.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.firesahc.xposed.godmodepro.R
import com.firesahc.xposed.godmodepro.rule.Rule
import com.firesahc.xposed.godmodepro.storage.RuleManager.Entry

private enum class Page(val title: Int) {
    HOME(R.string.app_name), SETTINGS(R.string.settings), LOGS(R.string.diagnostic_logs), GUIDE(R.string.guide),
    ABOUT(R.string.about), RULES(R.string.app_rules), DETAILS(R.string.rule_details),
    IMPORT(R.string.transfer_import), EXPORT(R.string.transfer_export)
}

@Composable
fun ManagerScreen(activity: MainActivity, model: ManagerModel) {
    GodModeTheme {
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
    var transferOrigin by rememberSaveable { mutableStateOf(Page.SETTINGS) }
    val transfer = model.transfer
    val transferring = page == Page.IMPORT || page == Page.EXPORT
    val albumScrolls = rememberSaveableStateHolder()
    val homeScroll = rememberLazyListState()
    val settingsScroll = rememberScrollState()
    val ruleScroll = rememberLazyListState()
    val app = model.apps?.find { it.pkg == pkg }
    val entry = app?.entries?.find { it.rule().id() == id }
    fun back() {
        when {
            transferring -> if (!transfer.committing) {
                transfer.reset()
                page = transferOrigin
            }
            page == Page.DETAILS -> page = detailOrigin
            page == Page.LOGS || page == Page.ABOUT -> page = Page.SETTINGS
            page != Page.HOME -> page = Page.HOME
            else -> query = null
        }
    }
    val picker = documentPicker(ActivityResultContracts.OpenDocument(), transfer::choosingImport) { uri ->
        if (page == Page.SETTINGS && !transfer.busy) {
            transferOrigin = page
            transfer.open(uri)
            page = Page.IMPORT
        }
    }
    fun export(entries: List<Entry>, partial: Boolean = false) {
        if (entries.isEmpty() || model.failed || model.saving || model.apps == null) {
            val message = when {
                model.failed -> R.string.rule_read_error
                model.saving || model.apps == null -> R.string.transfer_loading
                else -> R.string.no_rules
            }
            Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
            if (model.failed) model.reload()
            return
        }
        transferOrigin = page
        transfer.beginExport(entries, partial)
        page = Page.EXPORT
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
                } else Row(verticalAlignment = Alignment.CenterVertically) {
                    if (home) {
                        Icon(painterResource(R.drawable.ic_angel_small), null,
                            Modifier.size(26.dp), tint = MaterialTheme.colors.primary)
                        Spacer(Modifier.width(14.dp))
                    }
                    Text(if (page == Page.RULES && app != null) app.label else stringResource(page.title),
                        fontWeight = if (home) FontWeight.Medium else FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            },
            navigationIcon = if (home && !search) null else ({
                IconButton(onClick = ::back, enabled = !transferring || !transfer.committing) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                }
            }),
            actions = {
                if (home && !search) {
                    IconButton(onClick = { query = "" }) {
                        Icon(Icons.Default.Search, stringResource(R.string.search_apps))
                    }
                    IconButton(onClick = { page = Page.SETTINGS }) {
                        Icon(Icons.Default.Settings, stringResource(R.string.settings))
                    }
                } else if (!model.failed && app != null &&
                    (page == Page.RULES || (page == Page.DETAILS && entry != null))) {
                    var menu by remember(page) { mutableStateOf(false) }
                    Box {
                        IconButton(onClick = { menu = true }, enabled = !model.saving) {
                            Icon(Icons.Default.MoreVert, stringResource(R.string.transfer_export))
                        }
                        DropdownMenu(menu, onDismissRequest = { menu = false }) {
                            if (page == Page.DETAILS && entry != null) {
                                DropdownMenuItem(onClick = { menu = false; export(listOf(entry), true) }) {
                                    Text(stringResource(R.string.transfer_export))
                                }
                            } else {
                                DropdownMenuItem(onClick = { menu = false; export(app.entries) }) {
                                    Text(stringResource(R.string.transfer_export_app))
                                }
                                DropdownMenuItem(onClick = {
                                    menu = false
                                    export(app.entries, true)
                                    transfer.selected = emptySet()
                                }) { Text(stringResource(R.string.transfer_choose)) }
                            }
                        }
                    }
                }
            },
            backgroundColor = MaterialTheme.colors.surface, contentColor = MaterialTheme.colors.onSurface,
            elevation = if (home) 2.dp else 0.dp
        )
        if (home || page == Page.RULES || page == Page.DETAILS) {
            if (model.failed) Preference(stringResource(R.string.rule_read_error), onClick = model::reload)
            else if (model.apps == null || model.saving) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        when (page) {
            Page.SETTINGS -> SettingsContent(activity, activity.shortcut, activity.overlay, activity.notificationsAllowed,
                scroll = settingsScroll,
                about = { page = Page.ABOUT },
                logs = { page = Page.LOGS },
                importRules = { picker(arrayOf("*/*")) },
                exportRules = { export(model.apps.orEmpty().flatMap { it.entries }) })
            Page.IMPORT, Page.EXPORT -> RuleTransferScreen(model, page == Page.IMPORT, ::back)
            Page.LOGS -> DiagnosticsScreen(model.apps.orEmpty())
            Page.GUIDE -> GuideContent()
            Page.ABOUT -> AboutContent()
            Page.HOME -> LazyColumn(state = homeScroll, contentPadding = PaddingValues(bottom = 16.dp)) {
                if (!search) {
                    item {
                        HomeHeading(stringResource(R.string.general))
                        EditorPermission(activity.editingEnabled, activity.overlay,
                            activity.notificationsAllowed && activity.shortcut, activity::updateEditorPermission)
                        Preference(stringResource(R.string.guide)) { page = Page.GUIDE }
                        Divider()
                    }
                }
                val results = model.apps?.takeUnless { model.failed }?.let { apps ->
                    val filter = query.orEmpty().trim()
                    if (filter.isEmpty()) apps else apps.filter {
                        it.label.contains(filter, true) || it.pkg.contains(filter, true)
                    }
                }
                item {
                    HomeHeading(stringResource(R.string.app_rules), results?.let { groups ->
                        stringResource(R.string.rule_app_count, groups.size, groups.sumOf { it.entries.size })
                    })
                }
                if (results != null) {
                    if (results.isEmpty()) item {
                        if (search) Preference(stringResource(R.string.no_match))
                        else Preference(stringResource(R.string.no_rules), stringResource(R.string.no_rules_hint))
                    }
                    items(results, key = { it.pkg }) { group ->
                        albumScrolls.SaveableStateProvider(group.pkg) {
                            AppRuleAlbum(group, model, onOpenApp = {
                                id = ""
                                pkg = group.pkg
                                ruleScroll.requestScrollToItem(0)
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
                RuleList(app, model, ruleScroll) { ruleId ->
                    id = ruleId
                    detailOrigin = Page.RULES
                    page = Page.DETAILS
                }
            }
            Page.DETAILS -> if (!model.failed && entry != null) RuleDetails(app.label, entry, model)
        }
    }
}

@Composable
internal fun kind(entry: Entry) = windowKind(entry.rule().window())

@Composable
internal fun windowKind(window: Rule.WindowSelector) = stringResource(when (window.kind()) {
    Rule.Kind.DIALOG -> R.string.dialog_kind
    Rule.Kind.POPUP -> R.string.popup_kind
    else -> R.string.page_kind
})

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
