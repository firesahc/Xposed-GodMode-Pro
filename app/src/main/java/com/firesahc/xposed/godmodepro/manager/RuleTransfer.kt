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
    private var adoptState by mutableStateOf<Set<String>>(emptySet())
    var adopt: Set<String>
        get() = adoptState
        set(value) { adoptState = value; replan() }
    var pictures by mutableStateOf(true)
    var busy by mutableStateOf(false)
        private set
    var committing by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var choosingImport = false
    var choosingExport = false
    private var partial = false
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
        val overrides = adopt
        planning = scope.launch {
            plan = withContext(Dispatchers.Default) {
                RuleImportPlanner.plan(source, input, keys, mode, overrides)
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
        adoptState = emptySet()
        replaceState = false
        pictures = true
        busy = false
        message = null
    }

    fun beginExport(entries: List<RuleManager.Entry>, partial: Boolean = false) {
        if (busy) return
        reset()
        this.partial = partial
        exportEntries = entries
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
                    is RuleArchiveCodec.Unsupported -> "不支持此备份格式或规则版本。请选择 GodMode Pro 的 V1 归档和第七版规则。"
                    is SecurityException -> "无法访问文件，请通过系统文件选择器重新选择。"
                    else -> "无法读取规则。请检查文件是否完整、大小是否超限及本地存储是否可用。"
                }
            } finally {
                if (isActive) busy = false
                temp?.let { withContext(NonCancellable + Dispatchers.IO) { it.close() } }
            }
        }
    }

    fun export(uri: Uri?) {
        if (uri == null || busy || selected.isEmpty()) return
        val entries = exportEntries
        val keys = selected
        val limited = partial
        val includeImages = pictures
        busy = true
        job = scope.launch {
            try {
                message = withContext(Dispatchers.IO) {
                    val files = RuleTransferFiles(context)
                    try { files.write(uri, store, entries, keys, limited, includeImages) }
                    finally { files.close() }
                }
                exportEntries = emptyList()
            } catch (failure: Exception) {
                val removed = withContext(NonCancellable + Dispatchers.IO) {
                    RuleTransferFiles.removeOutput(context, uri)
                }
                ensureActive()
                message = (if (failure is RuleImportPlanner.Stale) "规则已变更，请返回重新选择。"
                    else "导出失败，请检查文件大小和存储空间。") +
                    if (removed) "" else "\n保存位置可能残留不完整文件。"
            } finally { if (isActive) busy = false }
        }
    }

    fun commit() {
        val confirmed = plan ?: return
        if (busy || confirmed.errors().isNotEmpty()) return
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
                val counts = confirmed.items().filter { it.applied() }.groupingBy { it.kind() }.eachCount()
                val skipped = confirmed.items().count { !it.applied() }
                message = buildString {
                    append("已处理 ${confirmed.batches().size} 个应用，规则变更 ${confirmed.changes()} 项。")
                    append("\n新增 ${counts[RuleImportPlanner.Kind.ADD] ?: 0} 条")
                    append("，替换 ${counts[RuleImportPlanner.Kind.CONFLICT] ?: 0} 条")
                    append("，更新开关 ${counts[RuleImportPlanner.Kind.STATE] ?: 0} 条")
                    append("，删除 ${counts[RuleImportPlanner.Kind.DELETE] ?: 0} 条。")
                    append("\n保留 $skipped 条，恢复 $written 张预览图。\n$result")
                }
                archive = null
                plan = null
                local = emptyList()
            } catch (_: RuleImportPlanner.Stale) {
                replaceState = false
                adoptState = emptySet()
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
