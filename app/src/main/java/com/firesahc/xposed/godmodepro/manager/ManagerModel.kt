package com.firesahc.xposed.godmodepro.manager

import android.app.Application
import android.content.pm.PackageManager
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.firesahc.xposed.godmodepro.R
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
    var notice by mutableStateOf<String?>(null)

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
        change(entries, if (enabled) R.string.rules_enabled else R.string.rules_disabled, onSuccess) {
            store.setEnabled(entries, enabled)
        }

    fun deleteRules(entries: List<Entry>, all: Boolean, onSuccess: () -> Unit = {}) =
        change(entries, R.string.rules_deleted, onSuccess) { store.deleteRules(entries, all) }

    private fun change(entries: List<Entry>, result: Int, onSuccess: () -> Unit, write: () -> Int) {
        if (entries.isEmpty() || saving || failed || transfer.busy || transfer.choosingExport) return
        saving = true
        viewModelScope.launch {
            try {
                access.withLock {
                    withContext(NonCancellable) {
                        val app = getApplication<Application>()
                        val changed = try {
                            withContext(Dispatchers.IO) { write() }
                        } catch (failure: RuntimeException) {
                            notice = app.getString(if (failure is RuleImportPlanner.Stale)
                                R.string.rule_selection_changed else R.string.rule_write_error)
                            read()
                            return@withContext
                        }
                        if (result == R.string.rules_deleted) invalidateRulePreviews()
                        read()
                        onSuccess()
                        val delivery = withContext(Dispatchers.IO) { store.deliverPending() }
                        notice = when {
                            failed -> app.getString(R.string.rules_reload_failed)
                            delivery == RuleManager.Delivery.PENDING || delivery == RuleManager.Delivery.PARTIAL ->
                                app.getString(R.string.rule_offline)
                            result == R.string.rules_deleted || entries.size > 1 -> app.getString(result, changed)
                            else -> null
                        }
                    }
                }
            } finally { saving = false }
        }
    }
}
