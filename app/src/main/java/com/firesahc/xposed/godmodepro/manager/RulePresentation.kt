package com.firesahc.xposed.godmodepro.manager

import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.res.stringResource
import com.firesahc.xposed.godmodepro.R
import com.firesahc.xposed.godmodepro.backup.RuleImportPlanner
import com.firesahc.xposed.godmodepro.rule.Rule

@Composable
internal fun rulePanelColor() = with(MaterialTheme.colors) {
    onSurface.copy(alpha = if (isLight) 0.045f else 0.07f).compositeOver(surface)
}

private fun Rule.ElementSelector.shortName() = text()?.value() ?: description()?.value()
    ?: resource()?.substringAfterLast('/') ?: viewClass()?.substringAfterLast('.')
    ?: parentClass()?.substringAfterLast('.') ?: path().joinToString("/")

internal fun ruleNames(rule: Rule) = (if (rule is Rule.ElementRule) listOf(rule.conditions())
    else rule.window().features()).map { it.self().shortName() to it.descendant()?.shortName() }

@Composable
internal fun ruleTitle(rule: Rule): String {
    val names = ruleNames(rule).map { (name, child) ->
        if (child == null) name else stringResource(R.string.rule_name_with_child, name, child)
    }
    return if (names.size == 1) names.first() else stringResource(R.string.rule_name_pair, names.first(), names.last())
}

@Composable
internal fun Rule.label() = stringResource(R.string.condition_label, operationLabel(), ruleTitle(this))

@Composable
internal fun Rule.operationLabel() = stringResource(when {
    this is Rule.WindowRule -> R.string.rule_close
    this is Rule.ElementRule && operation() is Rule.Modify -> R.string.modify_element
    this is Rule.ElementRule && (operation() as? Rule.Remove)?.invisible() == true -> R.string.rule_remove_keep
    else -> R.string.remove_element
})

@Composable
internal fun transferWindowCaption(rule: Rule, heading: String, hint: WindowHint?): String {
    if (hint == null || rule is Rule.WindowRule && hint.repeatsName(rule)) return heading
    return stringResource(R.string.condition_label, heading, hint.render())
}

internal fun modificationFields(op: Rule.Modify) = listOfNotNull(op.width()?.let { R.string.rule_width },
    op.height()?.let { R.string.rule_height }, op.alpha()?.let { R.string.op_alpha },
    op.textSize()?.let { R.string.rule_size }, op.text()?.let { if (it.isEmpty()) R.string.op_clear else R.string.element_text },
    op.image()?.let { R.string.rule_image })

@Composable
internal fun ruleActionSummary(rule: Rule): String {
    if (rule !is Rule.ElementRule) return rule.operationLabel()
    val root = rule.target() == Rule.Target.ITEM_ROOT
    return when (val op = rule.operation()) {
        is Rule.Remove -> {
            val action = stringResource(when {
                root -> R.string.rule_remove_card
                rule.item() != null -> R.string.rule_remove_item
                else -> R.string.remove_element
            })
            if (op.invisible()) stringResource(R.string.condition_label, action, stringResource(R.string.remove_keep))
            else action
        }
        is Rule.Modify -> {
            val fields = modificationFields(op).map { stringResource(it) }
            stringResource(when {
                root -> R.string.rule_modify_card
                rule.item() != null -> R.string.rule_modify_item
                else -> R.string.rule_modify
            }, fields.joinToString(stringResource(R.string.rule_field_separator)))
        }
    }
}

internal fun Rule.WindowSelector.shortHost() =
    host().substringAfter('/').removePrefix(host().substringBefore('/') + ".")

/** Conflicts belong to applied rules, checkboxes belong to archive rows. */
internal fun overlappingImportKeys(plan: RuleImportPlanner.Plan): Set<String> {
    val overlaps = plan.batches().flatMapTo(mutableSetOf()) { batch ->
        overlappingModifications(batch.after().filter { it.enabled() }.map { it.rule() })
    }
    return plan.items().mapNotNullTo(mutableSetOf()) {
        if (it.applied() && it.appliedTarget() in overlaps) it.key() else null
    }
}

/** Static warning only. Different selectors may still resolve to the same view at runtime. */
internal fun overlappingModifications(enabled: List<Rule>): Set<Rule> {
    val first = mutableMapOf<Pair<Rule.ElementTargetSelector, Int>, Rule>()
    val overlaps = mutableSetOf<Rule>()
    for (rule in enabled) {
        if (rule !is Rule.ElementRule) continue
        val op = rule.operation() as? Rule.Modify ?: continue
        listOf(op.width(), op.height(), op.alpha(), op.textSize(), op.text(), op.image())
            .forEachIndexed { index, value ->
                if (value != null) {
                    first.putIfAbsent(rule.selector() to index, rule)?.let {
                        overlaps.add(it)
                        overlaps.add(rule)
                    }
                }
            }
    }
    return overlaps
}

// Compare complete field values, including match mode and source, before translating any labels.
internal enum class HintField(val label: Int) {
    TEXT(R.string.element_text),
    DESCRIPTION(R.string.element_description),
    RESOURCE(R.string.editor_resource),
    CHILD_PATH(R.string.editor_descendant_path),
    PATH(R.string.absolute_path),
    PARENT(R.string.editor_parent),
    TYPE(R.string.element_type),
    OWNER(R.string.owner_class),
    HOST(R.string.host_page)
}

internal data class WindowHint(
    val slot: Int, val child: Boolean, val field: HintField, val value: String,
    val mode: Rule.Mode? = null, val group: Int? = null
) {
    fun repeatsName(rule: Rule.WindowRule): Boolean {
        if (group != null || slot < 0 || field != HintField.TEXT || mode != Rule.Mode.EXACT) return false
        val feature = rule.window().features()[slot]
        return value == (if (child) feature.descendant() else feature.self())?.text()?.value()
    }

    @Composable
    fun render(): String {
        val source = when {
            slot < 0 -> ""
            child -> stringResource(R.string.rule_child_slot, slot + 1)
            else -> stringResource(R.string.rule_feature_slot, slot + 1)
        }
        val line = when {
            slot < 0 -> value
            mode != null -> stringResource(R.string.rule_hint_mode, source, stringResource(field.label),
                stringResource(modeLabel(mode)), value)
            else -> stringResource(R.string.rule_hint, source, stringResource(field.label), value)
        }
        return group?.let { stringResource(R.string.rule_group_hint, it, line) } ?: line
    }
}

internal fun modeLabel(mode: Rule.Mode) = when (mode) {
    Rule.Mode.EXACT -> R.string.mode_exact
    Rule.Mode.CONTAINS -> R.string.mode_contains
    Rule.Mode.PREFIX -> R.string.mode_prefix
    Rule.Mode.SUFFIX -> R.string.mode_suffix
}

private fun Rule.ElementSelector.hints(slot: Int, child: Boolean) = listOfNotNull(
    text()?.let { WindowHint(slot, child, HintField.TEXT, it.value(), it.mode()) },
    description()?.let { WindowHint(slot, child, HintField.DESCRIPTION, it.value(), it.mode()) },
    resource()?.let { WindowHint(slot, child, HintField.RESOURCE, it) },
    path()?.let { WindowHint(slot, child, if (child) HintField.CHILD_PATH else HintField.PATH,
        it.joinToString("/")) },
    parentClass()?.let { WindowHint(slot, child, HintField.PARENT, it) },
    viewClass()?.let { WindowHint(slot, child, HintField.TYPE, it) }
)

internal fun windowHints(windows: List<Rule.WindowSelector>): Map<Rule.WindowSelector, WindowHint?> {
    val result = mutableMapOf<Rule.WindowSelector, WindowHint?>()
    windows.distinct().groupBy { it.kind() to it.shortHost() }.values.forEach { peers ->
        val hints = peers.map { window ->
            buildList {
                window.features().forEachIndexed { slot, marker ->
                    addAll(marker.self().hints(slot, false))
                    marker.descendant()?.let { addAll(it.hints(slot, true)) }
                }
                window.owner()?.let { add(WindowHint(-1, false, HintField.OWNER, it)) }
            }
        }
        val counts = hints.flatten().groupingBy { it }.eachCount()
        peers.forEachIndexed { index, window ->
            val lines = hints[index]
            result[window] = if (peers.size == 1) lines.firstOrNull()
                else lines.firstOrNull { counts[it] == 1 }
                    ?: (lines.firstOrNull() ?: WindowHint(-1, false, HintField.HOST, window.host()))
                        .copy(group = index + 1)
        }
    }
    return result
}
