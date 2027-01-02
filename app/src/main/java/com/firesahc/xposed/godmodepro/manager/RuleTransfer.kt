package com.firesahc.xposed.godmodepro.manager

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.*
import com.firesahc.xposed.godmodepro.backup.RuleArchive
import com.firesahc.xposed.godmodepro.backup.RuleArchiveCodec
import com.firesahc.xposed.godmodepro.backup.RuleImportPlanner
import com.firesahc.xposed.godmodepro.storage.RuleManager
import kotlinx.coroutines.*

internal sealed interface TransferResult {
    data class Imported(
        val apps: Int, val added: Int, val replaced: Int, val skipped: Int,
        val pictures: Int, val delivery: RuleManager.Delivery
    ) : TransferResult
    data class Exported(val apps: Int, val rules: Int, val disabled: Int, val pictures: Int) : TransferResult

    enum class Failure : TransferResult {
        UNSUPPORTED, IMPORT_PREVIEW, PERMISSION, READ, EXPORT_STALE, EXPORT_PREVIEW, OUTPUT, EXPORT,
        IMPORT_STALE, LOCAL_READ, WRITE
    }
}

internal fun RuleImportPlanner.Plan.committed(pictures: Int, delivery: RuleManager.Delivery): TransferResult.Imported {
    val added = items().count { it.applied() && it.kind() == RuleImportPlanner.Kind.ADD }
    return TransferResult.Imported(batches().size, added, changes() - added, items().count { !it.applied() },
        pictures, delivery)
}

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
    var result by mutableStateOf<TransferResult?>(null)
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

    fun clearResult() { result = null }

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
        result = null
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
                result = when (failure) {
                    is RuleArchiveCodec.Unsupported -> TransferResult.Failure.UNSUPPORTED
                    is RuleArchiveCodec.InvalidPreview -> TransferResult.Failure.IMPORT_PREVIEW
                    is SecurityException -> TransferResult.Failure.PERMISSION
                    else -> TransferResult.Failure.READ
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
        committing = true
        busy = true
        job = scope.launch {
            try {
                result = withContext(Dispatchers.IO) {
                    val files = RuleTransferFiles(context)
                    try { files.write(uri, store, entries, keys) }
                    finally { files.close() }
                }
                exportEntries = emptyList()
            } catch (failure: Exception) {
                ensureActive()
                result = when (failure) {
                    is RuleImportPlanner.Stale -> TransferResult.Failure.EXPORT_STALE
                    is RuleArchiveCodec.InvalidPreview -> TransferResult.Failure.EXPORT_PREVIEW
                    is RuleTransferFiles.OutputFailure -> TransferResult.Failure.OUTPUT
                    else -> TransferResult.Failure.EXPORT
                }
                return@launch
            } finally {
                committing = false
                busy = false
            }
        }
    }

    fun commit() {
        val confirmed = plan ?: return
        if (busy || confirmed.changes() == 0 || confirmed.errors().isNotEmpty()) return
        busy = true
        committing = true
        job = scope.launch {
            try {
                val (written, delivery) = try {
                    save(confirmed)
                } catch (_: RuleImportPlanner.Stale) {
                    replaceState = false
                    plan = null
                    result = try {
                        local = withContext(Dispatchers.IO) { store.list() }
                        replan()
                        TransferResult.Failure.IMPORT_STALE
                    } catch (_: Exception) {
                        ensureActive()
                        archive = null
                        TransferResult.Failure.LOCAL_READ
                    }
                    return@launch
                } catch (_: Exception) {
                    ensureActive()
                    result = TransferResult.Failure.WRITE
                    return@launch
                }
                archive = null
                plan = null
                local = emptyList()
                result = confirmed.committed(written, delivery)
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
