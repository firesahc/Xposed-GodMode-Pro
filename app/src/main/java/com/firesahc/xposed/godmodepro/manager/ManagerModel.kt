package com.firesahc.xposed.godmodepro.manager

import android.app.Application
import android.content.pm.PackageManager
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.firesahc.xposed.godmodepro.backup.RuleImportPlanner
import com.firesahc.xposed.godmodepro.rule.Rule
import com.firesahc.xposed.godmodepro.storage.RuleManager
import com.firesahc.xposed.godmodepro.storage.RuleManager.Entry
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.text.Collator

data class AppRules(val pkg: String, val label: String, val icon: ImageBitmap?, val entries: List<Entry>) {
    // Keep album order and ID lookup independent of the grouped list shown on the rules page.
    internal val windows = entries.groupBy { it.rule().window() }
        .map { (window, rows) -> WindowGroup(window, rows) }
}

internal class WindowGroup(val window: Rule.WindowSelector, val entries: List<Entry>) {
    val enabledCount = entries.count { it.enabled() }
}

internal sealed interface RuleChange {
    data class SetEnabled(val enabled: Boolean) : RuleChange
    data class Delete(val all: Boolean) : RuleChange

    fun applied(changed: Int, multiple: Boolean, reloadFailed: Boolean,
                delivery: RuleManager.Delivery): RuleNotice? = when {
        reloadFailed -> RuleNotice.Status.RELOAD
        delivery == RuleManager.Delivery.PENDING || delivery == RuleManager.Delivery.PARTIAL ->
            RuleNotice.Status.PENDING
        this is Delete || multiple -> RuleNotice.Applied(this, changed)
        else -> null
    }
}

internal sealed interface RuleNotice {
    data class Applied(val change: RuleChange, val count: Int) : RuleNotice
    enum class Status : RuleNotice { STALE, WRITE, RELOAD, PENDING }
}

class ManagerModel(app: Application) : AndroidViewModel(app) {
    internal val actions = RuleActions()
    private val store = RuleManager(app)
    private val access = Mutex()
    internal val transfer = RuleTransfer(app, viewModelScope, store) { plan ->
        saving = true
        try {
            access.withLock {
                withContext(NonCancellable) {
                    val pictures = withContext(Dispatchers.IO) { store.importRules(plan) }
                    invalidateRulePreviews()
                    read()
                    pictures to withContext(Dispatchers.IO) { store.deliverPending() }
                }
            }
        } finally { saving = false }
    }

    override fun onCleared() {
        transfer.reset()
        super.onCleared()
    }

    private val pm = app.packageManager
    var apps by mutableStateOf<List<AppRules>?>(null)
        private set
    var failed by mutableStateOf(false)
        private set
    var saving by mutableStateOf(false)
        private set
    internal var notice by mutableStateOf<RuleNotice?>(null)

    private fun group(pkg: String, entries: List<Entry>): AppRules {
        return try {
            val info = pm.getApplicationInfo(pkg, 0)
            AppRules(pkg, info.loadLabel(pm).toString(),
                info.loadIcon(pm).toBitmap(112, 112).asImageBitmap(), entries)
        } catch (_: PackageManager.NameNotFoundException) {
            AppRules(pkg, pkg, null, entries)
        }
    }

    private suspend fun read() {
        try {
            apps = withContext(Dispatchers.IO) {
                val order = Collator.getInstance()
                store.list().groupBy { it.rule().packageName() }
                    .map { (pkg, entries) -> group(pkg, entries) }
                    .sortedWith(compareBy(order) { it.label })
            }
            failed = false
        } catch (_: RuntimeException) {
            currentCoroutineContext().ensureActive()
            failed = true
        }
    }

    fun reload() {
        viewModelScope.launch {
            access.withLock {
                read()
                withContext(Dispatchers.IO) { store.deliverPending() }
            }
        }
    }

    fun setEnabled(entries: List<Entry>, enabled: Boolean, onSuccess: () -> Unit = {}) =
        change(entries, RuleChange.SetEnabled(enabled), onSuccess)

    fun deleteRules(entries: List<Entry>, all: Boolean, onSuccess: () -> Unit = {}) =
        change(entries, RuleChange.Delete(all), onSuccess)

    private fun change(entries: List<Entry>, operation: RuleChange, onSuccess: () -> Unit) {
        if (entries.isEmpty() || saving || failed || transfer.busy || transfer.choosingExport) return
        saving = true
        viewModelScope.launch {
            try {
                access.withLock {
                    withContext(NonCancellable) {
                        val changed = try {
                            withContext(Dispatchers.IO) {
                                when (operation) {
                                    is RuleChange.SetEnabled -> store.setEnabled(entries, operation.enabled)
                                    is RuleChange.Delete -> store.deleteRules(entries, operation.all)
                                }
                            }
                        } catch (failure: RuntimeException) {
                            notice = if (failure is RuleImportPlanner.Stale) RuleNotice.Status.STALE
                                else RuleNotice.Status.WRITE
                            read()
                            return@withContext
                        }
                        if (operation is RuleChange.Delete) invalidateRulePreviews()
                        read()
                        onSuccess()
                        val delivery = withContext(Dispatchers.IO) { store.deliverPending() }
                        notice = operation.applied(changed, entries.size > 1, failed, delivery)
                    }
                }
            } finally { saving = false }
        }
    }
}
