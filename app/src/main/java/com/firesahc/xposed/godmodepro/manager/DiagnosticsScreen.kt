package com.firesahc.xposed.godmodepro.manager

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.firesahc.xposed.godmodepro.R
import com.firesahc.xposed.godmodepro.diagnostics.store.*
import kotlinx.coroutines.*
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date

internal class IncompleteExport(cause: Exception) : java.io.IOException(cause)

internal suspend fun writeDiagnosticExport(
    validate: () -> Unit,
    open: () -> OutputStream?,
    delete: () -> Boolean,
    write: suspend (OutputStream) -> Unit
) {
    validate()
    currentCoroutineContext().ensureActive()
    // A returned URI alone does not establish that we started writing the document.
    val stream = checkNotNull(open())
    try {
        stream.use {
            currentCoroutineContext().ensureActive()
            write(it)
        }
    } catch (failure: Exception) {
        val removed = runCatching(delete).getOrDefault(false)
        if (!removed && failure !is CancellationException) throw IncompleteExport(failure)
        throw failure
    }
}

private enum class DiagnosticDialog(@StringRes val title: Int) {
    DETAIL(R.string.diagnostic_detail_title),
    CLEAR(R.string.diagnostic_clear_title),
    EXPORT(R.string.diagnostic_export_title)
}

private enum class CollectionMode(val value: Int, @StringRes val label: Int) {
    OFF(0, R.string.diagnostic_mode_off),
    WARN(1, R.string.diagnostic_mode_warn),
    BASIC(2, R.string.diagnostic_mode_basic),
    DETAIL(3, R.string.diagnostic_mode_detail)
}

private val domains = mapOf(
    "" to R.string.diagnostic_all_domains,
    "MANAGER" to R.string.diagnostic_manager_domain,
    "SYSTEM" to R.string.diagnostic_system_domain,
    "TARGET" to R.string.diagnostic_target_domain
)
private val durations = mapOf(
    30 to R.string.diagnostic_half_hour,
    360 to R.string.diagnostic_six_hours,
    1440 to R.string.diagnostic_day,
    0 to R.string.diagnostic_all_time
)
private val levels = listOf("", "ERROR", "WARN", "INFO", "DEBUG")

internal fun diagnosticFilter(domain: String, level: String, text: String, minutes: Int) = LogFilter(
    domain.takeIf { it in domains }.orEmpty(),
    level.takeIf { it in levels }.orEmpty(),
    text.take(128),
    minutes.takeIf { it in durations } ?: 30
)

private sealed interface DiagnosticLoad {
    val page: LogPage?
    data class Loading(override val page: LogPage? = null) : DiagnosticLoad
    data class Ready(val reader: LogReader, override val page: LogPage) : DiagnosticLoad
    data class Failed(@StringRes val reason: Int, override val page: LogPage? = null) : DiagnosticLoad
}

@Composable private fun <T> Choice(
    options: Collection<T>,
    selected: String,
    label: @Composable (T) -> String,
    enabled: Boolean = true,
    pick: (T) -> Unit
) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton({ open = true }, enabled = enabled) { Text(selected) }
        DropdownMenu(open && enabled, { open = false }) {
            options.forEach { value ->
                DropdownMenuItem({ open = false; pick(value) }) { Text(label(value)) }
            }
        }
    }
}

@Composable private fun Health(snapshot: LogReader, dates: SimpleDateFormat) {
    val health = snapshot.stats ?: return
    val resources = LocalContext.current.resources
    val state = when (health.policy()) {
        "applied" -> stringResource(R.string.diagnostic_policy_applied, health.confirmed(), health.targets(),
            dates.format(Date(health.observedMs())))
        "read" -> stringResource(R.string.diagnostic_policy_read)
        else -> stringResource(R.string.diagnostic_policy_wait)
    }
    val summary = buildString {
        appendLine(state)
        if (health.lowSpace()) appendLine(resources.getString(R.string.diagnostic_low_space))
        for ((lane, values) in health.lanes()) {
            val name = when (lane) {
                "SYSTEM" -> R.string.diagnostic_system
                "TARGET" -> R.string.diagnostic_target
                else -> R.string.diagnostic_manager
            }
            appendLine(resources.getString(R.string.diagnostic_lane, resources.getString(name),
                values["queued"], values["appended"], values["synced"]))
        }
        append(resources.getString(R.string.diagnostic_counts, health.dropped(), health.errors()))
        if (health.syncMs() > 0) {
            appendLine()
            append(resources.getString(R.string.diagnostic_sync_time, dates.format(Date(health.syncMs()))))
        }
    }
    Preference(snapshot.usage, summary)
}

@Composable internal fun DiagnosticsScreen(apps: List<AppRules>) {
    val scope = rememberCoroutineScope()
    val resolver = LocalContext.current.contentResolver
    val locale = LocalConfiguration.current.locales[0]
    val dates = remember(locale) { SimpleDateFormat("MM-dd HH:mm:ss.SSS", locale) }
    var domain by rememberSaveable { mutableStateOf("") }
    var level by rememberSaveable { mutableStateOf("") }
    var minutes by rememberSaveable { mutableIntStateOf(30) }
    var text by rememberSaveable { mutableStateOf("") }
    var pkg by rememberSaveable { mutableStateOf("") }
    var dialog by remember { mutableStateOf<DiagnosticDialog?>(null) }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<Int?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var store by remember { mutableStateOf(DiagnosticsStore.get()) }
    var mode by remember { mutableStateOf(CollectionMode.BASIC) }
    var remaining by remember { mutableLongStateOf(0) }
    var frozen by remember { mutableStateOf<LogReader?>(null) }
    var clearing by remember { mutableStateOf(false) }
    val filter = diagnosticFilter(domain, level, text, minutes)
    var load by remember(filter) { mutableStateOf<DiagnosticLoad>(DiagnosticLoad.Loading()) }
    val reader = (load as? DiagnosticLoad.Ready)?.reader
    val activeReader by rememberUpdatedState(reader)
    val page = load.page

    fun action(@StringRes success: Int, work: suspend (DiagnosticsStore) -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { work(checkNotNull(store)) }
                notice = success
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: IncompleteExport) { notice = R.string.diagnostic_export_partial }
            catch (_: Exception) {
                notice = if (clearing) R.string.diagnostic_clear_failed else R.string.diagnostic_action_failed
            } finally { clearing = false; busy = false; refresh++ }
        }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val request = frozen
        frozen = null
        if (uri != null) {
            if (request == null) notice = R.string.diagnostic_request_expired
            else action(R.string.diagnostic_exported) {
                writeDiagnosticExport(
                    validate = request::checkCurrent,
                    open = { resolver.openOutputStream(uri, "wt") },
                    delete = { resolver.delete(uri, null, null) > 0 },
                    write = request::export
                )
            }
        }
    }
    LaunchedEffect(store, refresh) {
        val logs = store ?: return@LaunchedEffect
        do {
            val selected = logs.mode()
            mode = CollectionMode.entries.firstOrNull { it.value == selected } ?: CollectionMode.BASIC
            remaining = logs.remainingMs()
            if (mode == CollectionMode.DETAIL) delay(1000)
        } while (mode == CollectionMode.DETAIL)
    }
    LaunchedEffect(filter, refresh, clearing) {
        if (clearing) return@LaunchedEffect
        // Only a refresh of the same filter can retain rows. Its old cursor is invalidated immediately.
        val previous = load.page
        load = DiagnosticLoad.Loading(previous)
        for (attempt in 1..20) {
            store = DiagnosticsStore.get()
            if (store != null) break
            delay(150)
        }
        val logs = store
        if (logs == null || logs.clearing()) {
            load = DiagnosticLoad.Failed(if (logs == null) R.string.diagnostic_unavailable else R.string.diagnostic_clear_failed)
            return@LaunchedEffect
        }
        delay(200)
        load = try {
            val ready = withContext(Dispatchers.IO) {
                val snapshot = LogReader(logs, filter)
                DiagnosticLoad.Ready(snapshot, snapshot.page())
            }
            if (clearing || logs.clearing()) DiagnosticLoad.Failed(R.string.diagnostic_clear_failed) else ready
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) {
            if (clearing || logs.clearing()) DiagnosticLoad.Failed(R.string.diagnostic_clear_failed)
            else DiagnosticLoad.Failed(R.string.diagnostic_read_failed, previous)
        }
    }
    val listState = rememberLazyListState()
    LazyColumn(Modifier.fillMaxWidth(), state = listState) {
        item {
            Section(stringResource(R.string.diagnostic_section))
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                Choice(CollectionMode.entries, stringResource(mode.label), { stringResource(it.label) }, !busy) { selected ->
                    if (selected == CollectionMode.DETAIL) {
                        pkg = store?.detailPackage().orEmpty()
                        dialog = DiagnosticDialog.DETAIL
                    } else action(R.string.diagnostic_policy_updated) { it.configure(selected.value, "") }
                }
                IconButton({ refresh++ }, enabled = !busy) {
                    Icon(Icons.Default.Refresh, stringResource(R.string.diagnostic_refresh))
                }
                TextButton({ dialog = DiagnosticDialog.EXPORT }, enabled = !busy && reader != null) {
                    Text(stringResource(R.string.diagnostic_export))
                }
                IconButton({ dialog = DiagnosticDialog.CLEAR }, enabled = !busy && store != null) {
                    Icon(Icons.Default.Delete, stringResource(R.string.diagnostic_clear))
                }
            }
            if (mode == CollectionMode.DETAIL) Preference(store?.detailPackage().orEmpty(),
                stringResource(R.string.diagnostic_detail_remaining, remaining / 1000))
            if (reader != null) Health(reader, dates)
            notice?.let { Preference(stringResource(it), onClick = { notice = null }) }
            GroupDivider()
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                Choice(domains.keys, stringResource(domains.getValue(filter.domain)),
                    { stringResource(domains.getValue(it)) }) { domain = it }
                val allLevels = stringResource(R.string.diagnostic_all_levels)
                Choice(levels, filter.level.ifEmpty { allLevels }, { it.ifEmpty { allLevels } }) { level = it }
                Choice(durations.keys, stringResource(durations.getValue(filter.minutes)),
                    { stringResource(durations.getValue(it)) }) { minutes = it }
            }
            OutlinedTextField(text, { text = it.take(128) }, Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                singleLine = true, label = { Text(stringResource(R.string.diagnostic_query)) })
            if (busy || load is DiagnosticLoad.Loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            (load as? DiagnosticLoad.Failed)?.let { Preference(stringResource(it.reason)) }
            if (page?.rows?.isEmpty() == true && load is DiagnosticLoad.Ready) {
                Preference(stringResource(if (mode == CollectionMode.OFF) R.string.diagnostic_disabled_empty
                    else R.string.diagnostic_filter_empty))
            }
            if (page != null && page.gaps > 0) Preference(stringResource(R.string.diagnostic_gaps, page.gaps),
                stringResource(R.string.diagnostic_gap_advice))
            if (page != null && page.jumps > 0) Preference(stringResource(R.string.diagnostic_jumps, page.jumps),
                stringResource(R.string.diagnostic_jump_advice))
        }
        items(page?.rows.orEmpty()) { row ->
            val explanation = explainDiagnostic(row)
            val event = row.optString("event")
            val title = stringResource(R.string.diagnostic_row_title, row.optString("level"),
                explanation?.let { stringResource(it.summary) } ?: event)
            val info = listOf("source", "status", "outcome", "reason", "errorCode", "phase", "appRef", "ruleRef",
                "traceRef", "revision", "windowSeq", "count", "durationUs", "sourceId", "sequence")
                .filter(row::has).joinToString("  ") { "$it=${row.optString(it)}" }
            val times = stringResource(R.string.diagnostic_row_times, dates.format(Date(row.optLong("receivedMs"))),
                dates.format(Date(row.optLong("timestamp"))), info)
            val summary = if (explanation == null) times else stringResource(R.string.diagnostic_row_advice,
                stringResource(explanation.action), event, times)
            SelectionContainer { Preference(title, summary) }
            GroupDivider()
        }
        if (page?.more == true && reader != null) item {
            TextButton(enabled = !busy, onClick = {
                if (reader !== activeReader) return@TextButton
                busy = true
                scope.launch {
                    try {
                        val next = withContext(Dispatchers.IO) { reader.page() }
                        if (reader === activeReader) {
                            load = DiagnosticLoad.Ready(reader, next)
                            listState.scrollToItem(0)
                        }
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { if (reader === activeReader) notice = R.string.diagnostic_stale }
                    finally { busy = false }
                }
            }) { Text(stringResource(R.string.diagnostic_next_page)) }
        }
    }
    val current = dialog ?: return
    AlertDialog(onDismissRequest = { dialog = null }, title = {
        Text(stringResource(current.title))
    }, text = {
        when (current) {
            DiagnosticDialog.DETAIL -> Column {
                OutlinedTextField(pkg, { pkg = it.take(255) },
                    label = { Text(stringResource(R.string.diagnostic_target_package)) }, singleLine = true)
                if (apps.isNotEmpty()) Choice(apps, stringResource(R.string.diagnostic_rule_apps), { it.label }) {
                    pkg = it.pkg
                }
                Summary(stringResource(R.string.diagnostic_detail_advice))
            }
            DiagnosticDialog.CLEAR -> Text(stringResource(R.string.diagnostic_clear_advice))
            DiagnosticDialog.EXPORT -> Text(stringResource(R.string.diagnostic_export_advice,
                stringResource(domains.getValue(filter.domain)), stringResource(durations.getValue(filter.minutes))))
        }
    }, confirmButton = {
        TextButton(onClick = {
            when (current) {
                DiagnosticDialog.DETAIL -> {
                    val selected = pkg.trim()
                    action(R.string.diagnostic_policy_updated) { it.configure(CollectionMode.DETAIL.value, selected) }
                }
                DiagnosticDialog.CLEAR -> {
                    clearing = true
                    load = DiagnosticLoad.Loading()
                    action(R.string.diagnostic_cleared) { it.clear() }
                }
                DiagnosticDialog.EXPORT -> {
                    frozen = reader ?: return@TextButton
                    try { export.launch("GodModePro-Diagnostics.zip") }
                    catch (_: Exception) { frozen = null; notice = R.string.diagnostic_picker_failed }
                }
            }
            dialog = null
        }, enabled = !busy && when (current) {
            DiagnosticDialog.DETAIL -> pkg.isNotBlank()
            DiagnosticDialog.CLEAR -> store != null
            DiagnosticDialog.EXPORT -> reader != null
        }) { Text(stringResource(R.string.diagnostic_confirm)) }
    }, dismissButton = { TextButton({ dialog = null }) { Text(stringResource(R.string.cancel)) } })
}
