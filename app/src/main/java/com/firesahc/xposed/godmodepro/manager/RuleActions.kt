package com.firesahc.xposed.godmodepro.manager

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.firesahc.xposed.godmodepro.R
import com.firesahc.xposed.godmodepro.storage.RuleManager.Entry

internal data class DeleteRequest(val label: String, val entries: List<Entry>, val all: Boolean)
internal data class QuickRule(val label: String, val entry: Entry, val showToggle: Boolean)

/** Keep the exact targets across rotation. Never reconstruct them from IDs after process death. */
internal class RuleActions {
    var selecting by mutableStateOf(false)
        private set
    var selected by mutableStateOf<Map<String, Entry>>(emptyMap())
        private set
    var deletion by mutableStateOf<DeleteRequest?>(null)
    var quick by mutableStateOf<QuickRule?>(null)

    fun start() { selecting = true }

    fun finish() {
        selecting = false
        selected = emptyMap()
    }

    fun toggle(entries: List<Entry>) {
        val remove = entries.all { it.transferKey() in selected }
        val next = selected.toMutableMap()
        for (entry in entries) {
            if (remove) next.remove(entry.transferKey()) else next.putIfAbsent(entry.transferKey(), entry)
        }
        selected = next
    }

    // Accept only the change committed by this request. Reconcile any other edits on reload.
    fun onEnabledChanged(entries: List<Entry>, enabled: Boolean) {
        if (!selecting) return
        val next = selected.toMutableMap()
        for (entry in entries) {
            val key = entry.transferKey()
            if (next[key] == entry && entry.enabled() != enabled) {
                next[key] = Entry(entry.rule(), enabled, entry.hasPreview())
            }
        }
        selected = next
    }

    fun onDeleted(entries: List<Entry>) {
        if (!selecting) return
        val next = selected.toMutableMap()
        for (entry in entries) next.remove(entry.transferKey(), entry)
        selected = next
    }

    private fun Entry.matchesTarget(other: Entry) =
        rule() == other.rule() && enabled() == other.enabled()

    // A preview can arrive while the user keeps the same rules checked.
    fun exportSelection(app: AppRules): List<Entry>? {
        val targets = selected.toMutableMap()
        val result = mutableListOf<Entry>()
        for (current in app.entries) {
            val original = targets.remove(current.transferKey()) ?: continue
            if (!original.matchesTarget(current)) return null
            result.add(current)
        }
        return result.takeIf { targets.isEmpty() && it.isNotEmpty() }
    }

    fun reconcile(apps: List<AppRules>): Boolean {
        val target = quick?.entry ?: deletion?.entries?.firstOrNull() ?: selected.values.firstOrNull() ?: return true
        val pkg = target.rule().packageName()
        val current = apps.find { it.pkg == pkg }?.entries.orEmpty().associateBy { it.transferKey() }
        fun matches(entry: Entry): Boolean {
            val fresh = current[entry.transferKey()] ?: return false
            return fresh.matchesTarget(entry)
        }
        if (quick?.entry?.let(::matches) == false) {
            quick = null
            return false
        }
        val request = deletion
        val valid = request == null || ((!request.all || request.entries.size == current.size) &&
            request.entries.all(::matches))
        if (!valid) deletion = null
        if (selected.values.all(::matches)) return valid
        selected = selected.filterValues(::matches)
        return false
    }
}

@Composable
internal fun RuleMenu(
    app: AppRules, entry: Entry?, model: ManagerModel, export: (List<Entry>) -> Unit,
    dismiss: () -> Unit
) {
    val actions = model.actions
    val entries = when {
        actions.selecting -> actions.selected.values.toList()
        entry != null -> listOf(entry)
        else -> app.entries
    }
    val enabled = entries.isNotEmpty() && !model.saving && !model.failed &&
        !model.transfer.busy && !model.transfer.choosingExport
    DropdownMenu(expanded = true, onDismissRequest = dismiss) {
        if (actions.selecting) {
            DropdownMenuItem(enabled = enabled && entries.any { !it.enabled() }, onClick = {
                dismiss()
                model.setEnabled(entries, true) { actions.onEnabledChanged(entries, true) }
            }) { Text(stringResource(R.string.rule_enable_selected)) }
            DropdownMenuItem(enabled = enabled && entries.any { it.enabled() }, onClick = {
                dismiss()
                model.setEnabled(entries, false) { actions.onEnabledChanged(entries, false) }
            }) { Text(stringResource(R.string.rule_disable_selected)) }
        } else if (entry == null) {
            DropdownMenuItem(enabled = enabled, onClick = { dismiss(); actions.start() }) {
                Text(stringResource(R.string.rule_select))
            }
        }
        DropdownMenuItem(enabled = enabled, onClick = { dismiss(); export(entries) }) {
            Text(stringResource(when {
                actions.selecting -> R.string.rule_export_selected
                entry == null -> R.string.transfer_export_app
                else -> R.string.transfer_export
            }))
        }
        DropdownMenuItem(enabled = enabled, onClick = {
            dismiss()
            val all = entry == null && (!actions.selecting || app.entries.all { it.transferKey() in actions.selected })
            actions.deletion = DeleteRequest(app.label, entries, all)
        }) {
            Text(stringResource(when {
                actions.selecting -> R.string.rule_delete_selected
                entry == null -> R.string.rule_delete_all
                else -> R.string.delete_rule
            }), color = if (enabled) MaterialTheme.colors.error else LocalContentColor.current.copy(alpha = ContentAlpha.disabled))
        }
    }
}

@Composable
private fun RuleSummary(label: String, entry: Entry) {
    val rule = entry.rule()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        RuleThumbnail(rule, rememberRuleThumbnail(entry))
        Column(Modifier.weight(1f).padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(ruleTitle(rule).ifBlank { rule.label() }, style = MaterialTheme.typography.subtitle1,
                maxLines = 3, overflow = TextOverflow.Ellipsis)
            val window = stringResource(R.string.rule_window_heading, kind(entry), rule.window().shortHost())
            Summary("$label · $window")
            Summary(ruleActionSummary(rule))
        }
    }
}

@Composable
internal fun RuleActionDialog(target: QuickRule, model: ManagerModel, export: (List<Entry>) -> Unit) {
    val (label, entry, showToggle) = target
    val entries = listOf(entry)
    val dismiss = { model.actions.quick = null }
    val enabled = !model.failed && !model.saving && !model.transfer.busy && !model.transfer.choosingExport
    Dialog(onDismissRequest = dismiss) {
        Surface(shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
                Box(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) { RuleSummary(label, entry) }
                Divider()
                if (showToggle) {
                    DropdownMenuItem(enabled = enabled, onClick = {
                        dismiss()
                        model.setEnabled(entries, !entry.enabled())
                    }) { Text(stringResource(if (entry.enabled()) R.string.rule_disable else R.string.rule_enable)) }
                }
                DropdownMenuItem(enabled = enabled, onClick = { dismiss(); export(entries) }) {
                    Text(stringResource(R.string.transfer_export))
                }
                DropdownMenuItem(enabled = enabled, onClick = {
                    dismiss()
                    model.actions.deletion = DeleteRequest(label, entries, all = false)
                }) { Text(stringResource(R.string.delete_rule), color = MaterialTheme.colors.error) }
                TextButton(onClick = dismiss, modifier = Modifier.align(Alignment.End).padding(end = 8.dp)) {
                    Text(stringResource(R.string.cancel))
                }
            }
        }
    }
}

@Composable
internal fun DeleteRuleDialog(request: DeleteRequest, model: ManagerModel) {
    val (label, entries, all) = request
    val dismiss = { model.actions.deletion = null }
    AlertDialog(onDismissRequest = dismiss,
        title = { Text(stringResource(if (all) R.string.rule_delete_all else R.string.delete_rule)) },
        text = {
            val prompt = when {
                all -> stringResource(R.string.delete_all_prompt, label, entries.size)
                entries.size == 1 -> stringResource(R.string.delete_prompt)
                else -> stringResource(R.string.delete_selected_prompt, label, entries.size)
            }
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                if (entries.size == 1) RuleSummary(label, entries.single())
                Text(prompt)
            }
        },
        confirmButton = {
            TextButton(enabled = !model.saving && !model.failed && model.apps != null, onClick = {
                dismiss()
                model.deleteRules(entries, all) { model.actions.onDeleted(entries) }
            }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colors.error)) {
                Text(stringResource(R.string.rule_delete))
            }
        }, dismissButton = {
            TextButton(onClick = dismiss) { Text(stringResource(R.string.cancel)) }
        })
}
