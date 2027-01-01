package com.firesahc.xposed.godmodepro.manager

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.*
import com.firesahc.xposed.godmodepro.backup.RuleArchive
import com.firesahc.xposed.godmodepro.backup.RuleArchiveCodec
import com.firesahc.xposed.godmodepro.backup.RuleImportPlanner
import com.firesahc.xposed.godmodepro.storage.RuleManager
import kotlinx.coroutines.*

/** Owned by ManagerModel. Selection survives recreation, but never auto-commits on restoration. */
internal class RuleTransfer(
    private val context: Context,
    private val scope: CoroutineScope,
    private val store: RuleManager,
    private val save: suspend (RuleImportPlanner.Plan) -> Pair<Int, RuleManager.Delivery>
) {
    var archive by mutableStateOf<RuleArchive?>(null)
        private set
    var local by mutableStateOf<List<RuleManager.Entry>>(emptyList())
        private set
    var exportEntries by mutableStateOf<List<RuleManager.Entry>>(emptyList())
        private set
    var plan by mutableStateOf<RuleImportPlanner.Plan?>(null)
        private set
    private var selectedState by mutableStateOf<Set<String>>(emptySet())
    var selected: Set<String>
        get() = selectedState
        set(value) { selectedState = value; replan() }
    private var replaceState by mutableStateOf(false)
    var replace: Boolean
        get() = replaceState
        set(value) { replaceState = value; replan() }
    var busy by mutableStateOf(false)
        private set
    var committing by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var choosingImport by mutableStateOf(false)
    var choosingExport by mutableStateOf(false)
    private var job: Job? = null
    private var planning: Job? = null
    private var workspace: RuleTransferFiles? = null

    private fun replan() {
        planning?.cancel()
        plan = null
        val input = archive ?: return
        val source = local
        val keys = selected
        val mode = replace
        planning = scope.launch {
            plan = withContext(Dispatchers.Default) {
                RuleImportPlanner.plan(source, input, keys, mode)
            }
        }
    }

    fun clearMessage() { message = null }

    fun reset() {
        if (committing) return
        choosingImport = false
        choosingExport = false
        job?.cancel()
        job = null
        planning?.cancel()
        val old = workspace
        workspace = null
        if (old != null) scope.launch(Dispatchers.IO + NonCancellable) { old.close() }
        archive = null
        plan = null
        local = emptyList()
        exportEntries = emptyList()
        selectedState = emptySet()
        replaceState = false
        busy = false
        message = null
    }

    fun beginExport(entries: List<RuleManager.Entry>) {
        if (busy) return
        reset()
        exportEntries = entries.toList()
        selected = entries.mapTo(mutableSetOf()) { it.transferKey() }
    }

    fun open(uri: Uri?) {
        if (uri == null || busy) return
        reset()
        busy = true
        job = scope.launch {
            var temp: RuleTransferFiles? = null
            try {
                val (input, baseline) = withContext(Dispatchers.IO) {
                    val files = RuleTransferFiles(context)
                    temp = files
                    files.read(uri) to store.list()
                }
                workspace = temp
                temp = null
                local = baseline
                archive = input
                selected = input.apps().flatMap { app ->
                    app.rows().map { app.packageName() + "/" + it.rule().id() }
                }.toSet()
            } catch (failure: Exception) {
                ensureActive()
                message = when (failure) {
                    is RuleArchiveCodec.Unsupported -> "不支持此文件格式或规则版本。请选择 GodMode Pro V1 或 V2 归档和第七版规则。"
                    is RuleArchiveCodec.InvalidPreview -> "规则预览图缺失或损坏，本次未导入。"
                    is SecurityException -> "无法访问文件，请通过系统文件选择器重新选择。"
                    else -> "无法读取规则。请检查文件是否完整、大小是否超限及本地存储是否可用。"
                }
            } finally {
                if (isActive) busy = false
                temp?.let { withContext(NonCancellable + Dispatchers.IO) { it.close() } }
            }
        }
    }

    fun export(uri: Uri?, onSuccess: () -> Unit = {}) {
        if (uri == null || busy || selected.isEmpty()) return
        val entries = exportEntries
        val keys = selected
        committing = true
        busy = true
        job = scope.launch {
            try {
                message = withContext(Dispatchers.IO) {
                    val files = RuleTransferFiles(context)
                    try { files.write(uri, store, entries, keys) }
                    finally { files.close() }
                }
                exportEntries = emptyList()
            } catch (failure: Exception) {
                ensureActive()
                message = when (failure) {
                    is RuleImportPlanner.Stale -> "规则已变更，请重新选择。"
                    is RuleArchiveCodec.InvalidPreview -> "规则预览图缺失或损坏，本次未导出。"
                    is RuleTransferFiles.OutputFailure -> "写入失败，目标文件可能不完整，请检查保存位置。"
                    else -> "导出失败，请检查文件大小和存储空间。"
                }
                return@launch
            } finally {
                committing = false
                busy = false
            }
            onSuccess()
        }
    }

    fun commit() {
        val confirmed = plan ?: return
        if (busy || confirmed.changes() == 0 || confirmed.errors().isNotEmpty()) return
        busy = true
        committing = true
        job = scope.launch {
            try {
                val (written, sync) = save(confirmed)
                val result = when (sync) {
                    RuleManager.Delivery.NONE -> "无需刷新运行中的应用。"
                    RuleManager.Delivery.SENT -> "已请求刷新运行中的应用。"
                    RuleManager.Delivery.PARTIAL -> "部分应用等待刷新。"
                    RuleManager.Delivery.PENDING -> "已保存到本地，等待连接模块后刷新。"
                }
                val added = confirmed.items().count { it.kind() == RuleImportPlanner.Kind.ADD }
                val skipped = confirmed.items().count { !it.applied() }
                message = buildString {
                    append("已处理 ${confirmed.batches().size} 个应用，共导入 ${confirmed.changes()} 条规则。")
                    append("\n新增 ${added} 条")
                    append("，覆盖 ${confirmed.changes() - added} 条。")
                    append("\n保留 $skipped 条，恢复 $written 张预览图。\n$result")
                }
                archive = null
                plan = null
                local = emptyList()
            } catch (_: RuleImportPlanner.Stale) {
                replaceState = false
                plan = null
                message = try {
                    local = withContext(Dispatchers.IO) { store.list() }
                    replan()
                    "本地规则已变化，本次未写入。请重新检查导入内容。"
                } catch (_: Exception) {
                    archive = null
                    "本地规则读取失败，请重新选择文件。"
                }
            } catch (_: Exception) {
                ensureActive()
                message = "规则写入失败，本次导入未提交。请检查存储空间后重试。"
            } finally {
                if (archive == null || !isActive) {
                    val old = workspace
                    workspace = null
                    if (old != null) withContext(NonCancellable + Dispatchers.IO) { old.close() }
                }
                committing = false
                busy = false
            }
        }
    }
}
