package com.firesahc.xposed.godmodepro.manager

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.firesahc.xposed.godmodepro.R
import com.firesahc.xposed.godmodepro.rule.Rule
import com.firesahc.xposed.godmodepro.storage.RuleManager.Entry

@Composable
internal fun RuleDetails(appLabel: String, entry: Entry, model: ManagerModel) {
    val rule = entry.rule()
    var confirm by rememberSaveable(rule.id()) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) {
        Row(Modifier.detailPanel(rulePanelColor()), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Summary(appLabel)
                Text(ruleTitle(rule), style = MaterialTheme.typography.h6,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                Summary(ruleActionSummary(rule))
            }
            val label = stringResource(R.string.rule_enabled)
            Switch(entry.enabled(), { model.change(entry, it) },
                modifier = Modifier.semantics { contentDescription = label }, enabled = !model.saving)
        }
        RuleScreenshot(entry)
        RuleDefinition(rule)
        TextButton(onClick = { confirm = true }, enabled = !model.saving,
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colors.error),
            modifier = Modifier.padding(top = 12.dp).fillMaxWidth().heightIn(min = 48.dp)) {
            Text(stringResource(R.string.delete_rule))
        }
    }
    if (confirm) DeleteRuleDialog(entry, model) { confirm = false }
}

@Composable
internal fun RuleDefinition(rule: Rule) {
    DetailSection(R.string.rule_window_conditions) { WindowConditions(rule.window()) }
    if (rule is Rule.ElementRule) {
        DetailSection(R.string.detail_element_conditions) { ElementMatch(rule) }
    }
    DetailSection(R.string.effect) { OperationDetails(rule) }
}

private fun Modifier.detailPanel(color: Color) = fillMaxWidth().padding(horizontal = 12.dp)
    .background(color, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 10.dp)

@Composable
private fun DetailSection(title: Int, content: @Composable () -> Unit) {
    Text(stringResource(title), Modifier.padding(start = 16.dp, top = 20.dp, bottom = 8.dp)
        .semantics { heading() }, style = MaterialTheme.typography.subtitle2)
    SelectionContainer { Column(Modifier.detailPanel(rulePanelColor())) { content() } }
}

@Composable
private fun Subheading(title: Int) {
    Text(stringResource(title), Modifier.padding(top = 6.dp, bottom = 4.dp).semantics { heading() },
        style = MaterialTheme.typography.subtitle2)
}

@Composable
private fun WindowConditions(window: Rule.WindowSelector) {
    Property(R.string.window_type, windowKind(window))
    Property(R.string.host_page, window.host().substringAfter('/'))
    window.owner()?.let { Property(R.string.owner_class, it) }
    window.title()?.let { Condition(R.string.title_match, it) }
    window.detail()?.let { Condition(R.string.detail_match, it) }
    window.contains()?.let {
        Subheading(R.string.window_marker)
        ElementConditions(it, R.string.absolute_path, R.string.window_marker_descendant)
    }
}

@Composable
private fun ElementMatch(rule: Rule.ElementRule) {
    val item = rule.item()
    if (item == null) {
        Subheading(R.string.unique_element)
    } else {
        Subheading(R.string.item_container)
        ElementAttributes(item.container(), R.string.absolute_path)
        item.rootClass()?.let { Property(R.string.item_root_class, it) }
        item.viewType()?.let { Property(R.string.item_type, it.toString()) }
        Subheading(R.string.feed_anchor)
    }
    ElementConditions(rule.conditions(), if (item == null) R.string.absolute_path else R.string.relative_path,
        R.string.editor_descendant)
}

@Composable
private fun ElementConditions(conditions: Rule.ElementConditions, pathLabel: Int, childLabel: Int) {
    ElementAttributes(conditions.self(), pathLabel)
    conditions.descendant()?.let {
        Column(Modifier.padding(start = 16.dp)) {
            Subheading(childLabel)
            ElementAttributes(it, R.string.editor_descendant_path)
        }
    }
}

@Composable
private fun ElementAttributes(selector: Rule.ElementSelector, pathLabel: Int) {
    selector.viewClass()?.let { Property(R.string.element_type, it) }
    selector.resource()?.let { Property(R.string.editor_resource, it) }
    selector.text()?.let { Condition(R.string.element_text, it) }
    selector.description()?.let { Condition(R.string.element_description, it) }
    selector.parentClass()?.let { Property(R.string.editor_parent, it) }
    selector.path()?.let { Property(pathLabel, it.joinToString(" / ")) }
}

@Composable
private fun Condition(label: Int, condition: Rule.TextCondition) {
    val mode = when (condition.mode()) {
        Rule.Mode.EXACT -> R.string.mode_exact
        Rule.Mode.CONTAINS -> R.string.mode_contains
        Rule.Mode.PREFIX -> R.string.mode_prefix
        Rule.Mode.SUFFIX -> R.string.mode_suffix
    }
    Property(stringResource(R.string.condition_label, stringResource(label), stringResource(mode))) {
        Text(condition.value(), style = MaterialTheme.typography.body2)
    }
}

@Composable
private fun OperationDetails(rule: Rule) {
    if (rule is Rule.WindowRule) {
        Property(R.string.feed_operation_target, stringResource(R.string.detail_window_target))
        Property(R.string.detail_action, rule.operationLabel())
    } else if (rule is Rule.ElementRule) {
        val target = when {
            rule.target() == Rule.Target.ITEM_ROOT -> R.string.feed_card
            rule.item() != null -> R.string.feed_element
            else -> R.string.detail_element_target
        }
        Property(R.string.feed_operation_target, stringResource(target))
        when (val op = rule.operation()) {
            is Rule.Remove -> {
                Property(R.string.detail_action, stringResource(R.string.remove))
                Property(R.string.detail_layout, stringResource(if (op.invisible()) R.string.remove_keep else R.string.remove_gone))
            }
            is Rule.Modify -> {
                Property(R.string.detail_action, stringResource(R.string.modify))
                op.width()?.let { Property(R.string.op_width, it.toString()) }
                op.height()?.let { Property(R.string.op_height, it.toString()) }
                op.alpha()?.let {
                    val percent = it.toString().toBigDecimal().movePointRight(2).stripTrailingZeros().toPlainString()
                    Property(R.string.op_alpha, "$percent%")
                }
                op.textSize()?.let { Property(R.string.op_size, it.toString()) }
                op.text()?.let {
                    if (it.isEmpty()) Property(R.string.element_text, stringResource(R.string.op_clear))
                    else Property(R.string.detail_replace_text, it)
                }
                op.image()?.let { Property(stringResource(R.string.op_image)) { ReplacementThumbnail(it) } }
            }
        }
    }
}

@Composable
private fun Property(label: Int, value: String) {
    Property(stringResource(label)) { Text(value, style = MaterialTheme.typography.body2) }
}

@Composable
private fun Property(label: String, value: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        if (maxWidth < 264.dp * scale) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Summary(label)
                value()
            }
        } else {
            Row {
                Box(Modifier.width(116.dp * scale).padding(end = 8.dp)) { Summary(label) }
                Box(Modifier.weight(1f)) { value() }
            }
        }
    }
}
