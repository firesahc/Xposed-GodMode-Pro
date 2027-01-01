package com.firesahc.xposed.godmodepro.manager

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.firesahc.xposed.godmodepro.diagnostics.store.*
import kotlinx.coroutines.*
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.*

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

@Composable private fun Choice(options: List<String>, selected: Int, pick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton({ open = true }) { Text(options[selected]) }
        DropdownMenu(open, { open = false }) {
            options.forEachIndexed { index, label ->
                DropdownMenuItem({ open = false; pick(index) }) { Text(label) }
            }
        }
    }
}

@Composable internal fun DiagnosticsScreen(apps: List<AppRules>) {
    val scope = rememberCoroutineScope()
    val resolver = LocalContext.current.contentResolver
    val dates = remember { SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.getDefault()) }
    val domains = listOf("", "MANAGER", "SYSTEM", "TARGET")
    val levels = listOf("", "ERROR", "WARN", "INFO", "DEBUG")
    val durations = listOf(30, 360, 1440, 0)
    var domain by rememberSaveable { mutableIntStateOf(0) }
    var level by rememberSaveable { mutableIntStateOf(0) }
    var time by rememberSaveable { mutableIntStateOf(0) }
    var text by rememberSaveable { mutableStateOf("") }
    var pkg by rememberSaveable { mutableStateOf("") }
    var dialog by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }
    var refresh by remember { mutableIntStateOf(0) }
    var page by remember { mutableStateOf<LogPage?>(null) }
    var reader by remember { mutableStateOf<LogReader?>(null) }
    var store by remember { mutableStateOf(DiagnosticsStore.get()) }
    var mode by remember { mutableIntStateOf(2) }
    var remaining by remember { mutableLongStateOf(0) }
    var frozen by remember { mutableStateOf<LogReader?>(null) }
    var clearing by remember { mutableStateOf(false) }
    val filter = LogFilter(domains[domain], levels[level], text, durations[time])
    fun action(success: String, work: suspend (DiagnosticsStore) -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { work(checkNotNull(store)) }
                notice = success
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: IncompleteExport) { notice = "导出失败，目标位置可能留有不完整文件，请手动删除" }
            catch (_: Exception) { notice = if (clearing) "清空未完成，请重启管理应用后检查" else "操作未完成，请检查存储状态后重试" }
            finally { clearing = false; busy = false; refresh++ }
        }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val request = frozen
        frozen = null
        if (uri != null) {
            if (request == null) notice = "导出请求已失效，请重新选择导出"
            else action("诊断包已导出") {
                writeDiagnosticExport(
                    validate = request::checkCurrent,
                    open = { resolver.openOutputStream(uri, "wt") },
                    delete = { resolver.delete(uri, null, null) > 0 },
                    write = request::export
                )
            }
        }
    }
    LaunchedEffect(refresh) {
        repeat(20) {
            store = DiagnosticsStore.get()
            if (store != null) return@LaunchedEffect
            delay(150)
        }
        notice = "日志存储不可用"
    }
    LaunchedEffect(store, refresh) {
        val logs = store ?: return@LaunchedEffect
        do {
            mode = logs.mode()
            remaining = logs.remainingMs()
            if (mode == 3) delay(1000)
        } while (mode == 3)
    }
    LaunchedEffect(store, filter, refresh, clearing) {
        page = null; reader = null
        val logs = store ?: return@LaunchedEffect
        if (clearing) return@LaunchedEffect
        if (logs.clearing()) { notice = "清空未完成，请重启管理应用后检查"; return@LaunchedEffect }
        delay(200)
        try {
            val (snapshot, first) = withContext(Dispatchers.IO) {
                val snapshot = LogReader(logs, filter)
                snapshot to snapshot.page()
            }
            if (!clearing && !logs.clearing()) { reader = snapshot; page = first }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { notice = "无法读取日志，请刷新" }
    }
    val listState = rememberLazyListState()
    LazyColumn(Modifier.fillMaxWidth(), state = listState) {
        item {
            Section("采集与存储")
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                Choice(listOf("关闭", "仅警告与错误", "基础", "详细 · 15 分钟"), mode) { selected ->
                    if (selected == 3) { pkg = store?.detailPackage().orEmpty(); dialog = "detail" }
                    else action("已更新本地策略") { it.configure(selected, "") }
                }
                IconButton({ refresh++ }, enabled = !busy) { Icon(Icons.Default.Refresh, "刷新") }
                TextButton({ dialog = "export" }, enabled = !busy && reader != null) { Text("导出") }
                IconButton({ dialog = "clear" }, enabled = !busy && store != null) { Icon(Icons.Default.Delete, "清空日志") }
            }
            if (mode == 3) Preference(store?.detailPackage().orEmpty(), "剩余 ${remaining / 1000} 秒")
            reader?.let { snapshot ->
                snapshot.stats?.let { health ->
                    val state = when (health.policy()) {
                        "applied" -> "系统已应用，目标确认 ${health.confirmed()}/${health.targets()} · " +
                            dates.format(Date(health.observedMs()))
                        "read" -> "系统已读取，等待确认"
                        else -> "策略待同步"
                    }
                    val summary = buildString {
                        appendLine(state)
                        if (health.lowSpace()) appendLine("存储空间不足，写入暂停")
                        for ((lane, values) in health.lanes()) {
                            val name = when (lane) { "SYSTEM" -> "系统"; "TARGET" -> "目标"; else -> "管理" }
                            appendLine("$name · 待处理 ${values["queued"]} · 已追加 ${values["appended"]} · 已同步 ${values["synced"]}")
                        }
                        append("本次运行丢弃 ${health.dropped()} · 写入异常 ${health.errors()}")
                        if (health.syncMs() > 0) append("\n最近同步 ${dates.format(Date(health.syncMs()))}")
                    }
                    Preference(snapshot.usage, summary)
                }
            }
            if (notice.isNotEmpty()) Preference(notice, onClick = { notice = "" })
            GroupDivider()
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                Choice(listOf("所有来源", "管理端", "系统端", "目标端"), domain) { domain = it }
                Choice(listOf("所有级别") + levels.drop(1), level) { level = it }
                Choice(listOf("30 分钟", "6 小时", "24 小时", "全部时间"), time) { time = it }
            }
            OutlinedTextField(text, { text = it.take(128) }, Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                singleLine = true, label = { Text("事件、应用别名、规则、请求或版本") })
            if (busy || page == null && notice.isEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (page?.rows?.isEmpty() == true) Preference(if (mode == 0) "采集已关闭，未找到历史记录" else "没有符合条件的记录")
            if ((page?.gaps ?: 0) > 0) Preference("读取缺口：${page?.gaps}", "部分分段或记录无法完整读取，请刷新后核对。")
            if ((page?.jumps ?: 0) > 0) Preference("序号跳变：${page?.jumps}", "可能发生乱序或丢失，不能据此判断业务失败。")
        }
        items(page?.rows.orEmpty()) { row ->
            val explanation = explainDiagnostic(row)
            val title = "${row.optString("level")} · ${explanation?.summary ?: row.optString("event")}"
            val info = listOf("source", "status", "outcome", "reason", "errorCode", "phase", "appRef", "ruleRef",
                "traceRef", "revision", "windowSeq", "count", "durationUs", "sourceId", "sequence")
                .filter(row::has).joinToString("  ") { "$it=${row.optString(it)}" }
            val advice = explanation?.let { "${it.action}\n${row.optString("event")} · " }.orEmpty()
            SelectionContainer { Preference(title, advice + "接收 " + dates.format(Date(row.optLong("receivedMs"))) +
                " · 发生 " + dates.format(Date(row.optLong("timestamp"))) + "\n" + info) }
            GroupDivider()
        }
        if (page?.more == true) item {
            TextButton(enabled = !busy, onClick = {
                val cursor = reader ?: return@TextButton
                busy = true
                scope.launch {
                    try {
                        val next = withContext(Dispatchers.IO) { cursor.page() }
                        if (cursor === reader) {
                            page = next
                            listState.scrollToItem(0)
                        }
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { if (cursor === reader) notice = "列表已变化，请刷新" }
                    finally { busy = false }
                }
            }) { Text("下一页（刷新返回首页）") }
        }
    }
    if (dialog.isNotEmpty()) AlertDialog(onDismissRequest = { dialog = "" }, title = {
        Text(when (dialog) { "detail" -> "限时详细诊断"; "clear" -> "清空全部日志？"; else -> "导出脱敏诊断包" })
    }, text = {
        when (dialog) {
            "detail" -> Column {
                OutlinedTextField(pkg, { pkg = it.take(255) }, label = { Text("目标应用包名") }, singleLine = true)
                if (apps.isNotEmpty()) Choice(listOf("已有规则的应用") + apps.map { it.label }, 0) {
                    if (it > 0) pkg = apps[it - 1].pkg
                }
                Summary("仅针对该应用开启 15 分钟，随后恢复基础模式。")
            }
            "clear" -> Text("同时清空管理端、系统端和目标端记录。已导出的文件不受影响。")
            else -> Text("${filter.domain.ifEmpty { "所有来源" }} · ${if (filter.minutes == 0) "全部时间" else "最近 ${filter.minutes} 分钟"}。仅导出符合筛选条件的诊断事件和健康统计，不含规则原文、截图及真实包名。")
        }
    }, confirmButton = {
        TextButton(onClick = {
            when (dialog) {
                "detail" -> action("已更新本地策略") { it.configure(3, pkg.trim()) }
                "clear" -> { clearing = true; reader = null; page = null; action("日志已清空") { it.clear() } }
                else -> {
                    frozen = reader ?: return@TextButton
                    try { export.launch("GodModePro-Diagnostics.zip") }
                    catch (_: Exception) { frozen = null; notice = "无法打开文档选择器" }
                }
            }
            dialog = ""
        }, enabled = !busy && (dialog != "detail" || pkg.isNotBlank())) { Text("确认") }
    }, dismissButton = { TextButton({ dialog = "" }) { Text("取消") } })
}
