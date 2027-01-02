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
    val actions = model.actions
    val transfer = model.transfer
    val transferring = page == Page.IMPORT || page == Page.EXPORT
    val selecting = page == Page.RULES && actions.selecting
    val exporting = !transferring && (transfer.busy || transfer.choosingExport)
    val locked = exporting || transfer.choosingExport || transfer.choosingImport || (selecting && model.saving)
    val albumScrolls = rememberSaveableStateHolder()
    val homeScroll = rememberLazyListState()
    val settingsScroll = rememberScrollState()
    val ruleScroll = rememberLazyListState()
    val app = model.apps?.find { it.pkg == pkg }
    val entry = app?.entries?.find { it.rule().id() == id }
    fun back() {
        when {
            locked -> return
            selecting -> actions.finish()
            transferring -> if (!transfer.committing) {
                transfer.reset()
                page = Page.SETTINGS
            }
            page == Page.DETAILS -> page = detailOrigin
            page == Page.LOGS || page == Page.ABOUT -> page = Page.SETTINGS
            page != Page.HOME -> page = Page.HOME
            else -> query = null
        }
    }
    val picker = documentPicker(ActivityResultContracts.OpenDocument(), transfer::choosingImport) { uri ->
        if (page == Page.SETTINGS && !transfer.busy) {
            transfer.open(uri)
            page = Page.IMPORT
        }
    }
    val create = documentPicker(ActivityResultContracts.CreateDocument("application/zip"),
        transfer::choosingExport, cancelled = { if (!transferring) transfer.reset() }) { uri ->
        if (transfer.exportEntries.isNotEmpty() && !transfer.busy) {
            transfer.export(uri)
        }
    }
    fun export(entries: List<Entry>) {
        if (transfer.choosingExport || transfer.choosingImport || transfer.busy) return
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
        val targets = if (selecting) app?.let(actions::exportSelection) else entries
        if (targets == null) {
            Toast.makeText(activity, R.string.rule_selection_changed, Toast.LENGTH_LONG).show()
            model.reload()
            return
        }
        transfer.beginExport(targets)
        if (page == Page.SETTINGS) page = Page.EXPORT
        else create(exportFileName(targets.first().rule().packageName()))
    }
    BackHandler(page != Page.HOME || query != null || locked) { back() }
    LaunchedEffect(page, model.apps, model.failed, model.saving, exporting) {
        val apps = model.apps
        if (apps != null && !model.failed && !model.saving && !exporting) {
            if (!actions.reconcile(apps)) {
                Toast.makeText(activity, R.string.rule_selection_changed, Toast.LENGTH_LONG).show()
            }
            if (page == Page.DETAILS && entry == null) page = detailOrigin
            if (page == Page.RULES && app == null) {
                actions.finish()
                page = Page.HOME
            }
        }
    }
    model.notice?.let { notice ->
        val text = when (notice) {
            is RuleNotice.Applied -> stringResource(when (val change = notice.change) {
                is RuleChange.Delete -> R.string.rules_deleted
                is RuleChange.SetEnabled -> if (change.enabled) R.string.rules_enabled else R.string.rules_disabled
            }, notice.count)
            is RuleNotice.Status -> stringResource(when (notice) {
                RuleNotice.Status.STALE -> R.string.rule_selection_changed
                RuleNotice.Status.WRITE -> R.string.rule_write_error
                RuleNotice.Status.RELOAD -> R.string.rules_reload_failed
                RuleNotice.Status.PENDING -> R.string.rule_offline
            })
        }
        LaunchedEffect(notice) {
            Toast.makeText(activity, text, Toast.LENGTH_LONG).show()
            model.notice = null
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
                    Text(when {
                        selecting && app != null -> stringResource(R.string.transfer_app_count,
                            actions.selected.size, app.entries.size)
                        page == Page.RULES && app != null -> app.label
                        else -> stringResource(page.title)
                    },
                        fontWeight = if (home) FontWeight.Medium else FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            },
            navigationIcon = if (home && !search) null else ({
                IconButton(onClick = ::back, enabled = !locked && (!transferring || !transfer.committing)) {
                    if (selecting) Icon(Icons.Default.Close, stringResource(R.string.cancel))
                    else Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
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
                    if (selecting) {
                        TextButton(enabled = !locked, onClick = { actions.toggle(app.entries) }) {
                            Text(stringResource(if (actions.selected.size == app.entries.size)
                                R.string.rule_clear_selection else R.string.transfer_all))
                        }
                    }
                    var menu by remember(page, app, selecting) { mutableStateOf(false) }
                    Box {
                        IconButton(onClick = { menu = true }, enabled = !model.saving && !locked) {
                            Icon(Icons.Default.MoreVert, stringResource(R.string.rule_actions))
                        }
                        if (menu) RuleMenu(app, entry.takeIf { page == Page.DETAILS }, model, ::export) {
                            menu = false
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
                about = { if (!transfer.choosingImport) page = Page.ABOUT },
                logs = { if (!transfer.choosingImport) page = Page.LOGS },
                importRules = { if (!transfer.busy && !transfer.choosingExport) picker(arrayOf("*/*")) },
                exportRules = { export(model.apps.orEmpty().flatMap { it.entries }) })
            Page.IMPORT, Page.EXPORT -> RuleTransferScreen(model, page == Page.IMPORT, ::back, create)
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
    actions.quick?.let { RuleActionDialog(it, model, ::export) }
    actions.deletion?.let { DeleteRuleDialog(it, model) }
    if (exporting) {
        AlertDialog(onDismissRequest = {}, text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.transfer_exporting))
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }, confirmButton = {})
    } else if (!transferring) {
        transfer.result?.let { result ->
            AlertDialog(onDismissRequest = transfer::reset, text = {
                Text(result.render(), Modifier.verticalScroll(rememberScrollState()))
            }, confirmButton = {
                TextButton(onClick = transfer::reset) { Text(stringResource(android.R.string.ok)) }
            })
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
