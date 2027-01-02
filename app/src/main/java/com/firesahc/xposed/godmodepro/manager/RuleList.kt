package com.firesahc.xposed.godmodepro.manager

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.firesahc.xposed.godmodepro.R
import com.firesahc.xposed.godmodepro.rule.Rule
import com.firesahc.xposed.godmodepro.storage.RuleManager.Entry

@Composable
internal fun RuleList(app: AppRules, model: ManagerModel, state: LazyListState, onOpenRule: (String) -> Unit) {
    val hints = remember(app.windows) { windowHints(app.windows.map { it.window }) }
    LazyColumn(state = state, contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 20.dp)) {
        app.windows.forEachIndexed { groupIndex, group ->
            item {
                WindowHeader(group, hints[group.window]?.render(), groupIndex == 0, model)
            }
            itemsIndexed(group.entries, key = { _, entry -> entry.rule().id() }) { index, entry ->
                val top = if (index == 0) 12.dp else 0.dp
                val bottom = if (index == group.entries.lastIndex) 12.dp else 0.dp
                Column(Modifier.clip(RoundedCornerShape(top, top, bottom, bottom)).background(rulePanelColor())) {
                    if (index > 0) Divider(Modifier.padding(start = 72.dp, end = 12.dp),
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.09f))
                    RuleRow(entry, model, onOpenRule) {
                        if (!model.saving) model.actions.quick = QuickRule(app.label, entry, showToggle = false)
                    }
                }
            }
        }
    }
}

@Composable
private fun WindowHeader(group: WindowGroup, hint: String?, first: Boolean, model: ManagerModel) {
    val window = group.window
    val secondary = MaterialTheme.colors.onSurface.copy(alpha = 0.68f)
    val actions = model.actions
    val count = if (actions.selecting) group.entries.count { it.transferKey() in actions.selected } else 0
    val checked = when (count) {
        0 -> ToggleableState.Off
        group.entries.size -> ToggleableState.On
        else -> ToggleableState.Indeterminate
    }
    val target = if (actions.selecting) Modifier.triStateToggleable(checked, enabled = !model.saving,
        role = Role.Checkbox) { actions.toggle(group.entries) }.heightIn(min = 48.dp) else Modifier
    Column(target.padding(horizontal = 4.dp).padding(top = if (first) 12.dp else 20.dp, bottom = 8.dp)
        .semantics { heading() }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.rule_window_heading, windowKind(window), window.shortHost()),
                Modifier.weight(1f).padding(end = 8.dp), style = MaterialTheme.typography.subtitle2,
                color = MaterialTheme.colors.primary,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (actions.selecting) stringResource(R.string.transfer_app_count, count, group.entries.size)
                else stringResource(R.string.rule_enabled_count, group.enabledCount, group.entries.size),
                style = MaterialTheme.typography.caption, color = secondary)
            if (actions.selecting) TriStateCheckbox(checked, onClick = null, enabled = !model.saving,
                modifier = Modifier.padding(horizontal = 12.dp))
        }
        if (hint != null) Text(hint, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.caption,
            color = secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun RuleDisabledBadge(modifier: Modifier) {
    Canvas(modifier) {
        drawCircle(Color.White)
        drawCircle(Color(0xFF555555), radius = size.minDimension / 2 - 1.dp.toPx())
        val d = size.minDimension
        val bar = Size(d * 0.125f, d * 0.375f)
        drawRect(Color.White, Offset(center.x - 1.5f * bar.width, center.y - bar.height / 2), bar)
        drawRect(Color.White, Offset(center.x + 0.5f * bar.width, center.y - bar.height / 2), bar)
    }
}

@Composable
internal fun RuleThumbnail(rule: Rule, image: ImageBitmap?, showDisabledBadge: Boolean = false) {
    val tint = MaterialTheme.colors.onSurface
    Box(Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)).background(tint.copy(alpha = 0.06f)),
        contentAlignment = Alignment.Center) {
        val content = if (showDisabledBadge) Modifier.alpha(0.8f) else Modifier
        if (image != null) Image(image, null, content.fillMaxSize())
        else Icon(ruleIcon(rule), null, content, tint = tint.copy(alpha = 0.55f))
        if (showDisabledBadge) RuleDisabledBadge(Modifier.align(Alignment.BottomEnd).padding(2.dp).size(14.dp))
    }
}

internal fun ruleIcon(rule: Rule) = when {
    rule is Rule.WindowRule -> Icons.Default.Close
    rule is Rule.ElementRule && rule.operation() is Rule.Modify -> Icons.Default.Edit
    else -> Icons.Default.Info
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RuleRow(entry: Entry, model: ManagerModel, onOpenRule: (String) -> Unit, more: () -> Unit) {
    val rule = entry.rule()
    val title = ruleTitle(rule)
    val tint = MaterialTheme.colors.onSurface
    val actions = model.actions
    val checked = actions.selecting && entry.transferKey() in actions.selected
    val background = if (checked) Modifier.background(MaterialTheme.colors.primary.copy(alpha = .08f)) else Modifier
    val target = if (actions.selecting) background.toggleable(checked, enabled = !model.saving,
        role = Role.Checkbox) { actions.toggle(listOf(entry)) }
    else Modifier.combinedClickable(onClick = { onOpenRule(rule.id()) },
        onLongClickLabel = stringResource(R.string.rule_actions), onLongClick = more)
    Row(Modifier.fillMaxWidth().then(target).heightIn(min = 72.dp)
        .padding(start = 12.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        RuleThumbnail(rule, rememberRuleThumbnail(entry), showDisabledBadge = actions.selecting && !entry.enabled())
        Column(Modifier.weight(1f).padding(start = 12.dp, end = 6.dp)) {
            Text(title, style = MaterialTheme.typography.subtitle1, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val summary = ruleActionSummary(rule)
            val spoken = if (actions.selecting) {
                val status = stringResource(if (entry.enabled()) R.string.transfer_enabled else R.string.rule_disabled)
                Modifier.clearAndSetSemantics { text = AnnotatedString("$summary · $status") }
            } else Modifier
            Text(summary, spoken.padding(top = 2.dp), style = MaterialTheme.typography.body2,
                color = tint.copy(alpha = 0.68f), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (actions.selecting) {
            Checkbox(checked, onCheckedChange = null, enabled = !model.saving,
                modifier = Modifier.padding(horizontal = 8.dp))
        } else {
            val label = stringResource(R.string.rule_enabled)
            Switch(entry.enabled(), { model.setEnabled(listOf(entry), it) },
                modifier = Modifier.semantics { contentDescription = "$label · $title" }, enabled = !model.saving)
        }
    }
}
