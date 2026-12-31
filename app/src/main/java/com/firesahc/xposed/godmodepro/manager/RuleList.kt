package com.firesahc.xposed.godmodepro.manager

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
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
internal fun RuleList(app: AppRules, model: ManagerModel, state: LazyListState, onOpenRule: (String) -> Unit) {
    val hints = remember(app.windows) { windowHints(app.windows.map { it.window }) }
    LazyColumn(state = state, contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 20.dp)) {
        app.windows.forEachIndexed { groupIndex, group ->
            item {
                WindowHeader(group, hints[group.window], groupIndex == 0)
            }
            itemsIndexed(group.entries, key = { _, entry -> entry.rule().id() }) { index, entry ->
                val top = if (index == 0) 12.dp else 0.dp
                val bottom = if (index == group.entries.lastIndex) 12.dp else 0.dp
                Column(Modifier.clip(RoundedCornerShape(top, top, bottom, bottom)).background(rulePanelColor())) {
                    if (index > 0) Divider(Modifier.padding(start = 72.dp, end = 12.dp),
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.09f))
                    RuleRow(entry, model, onOpenRule)
                }
            }
        }
    }
}

@Composable
private fun WindowHeader(group: WindowGroup, hint: String?, first: Boolean) {
    val window = group.window
    val secondary = MaterialTheme.colors.onSurface.copy(alpha = 0.68f)
    Column(Modifier.padding(horizontal = 4.dp).padding(top = if (first) 12.dp else 20.dp, bottom = 8.dp)
        .semantics { heading() }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.rule_window_heading, windowKind(window), window.shortHost()),
                Modifier.weight(1f).padding(end = 8.dp), style = MaterialTheme.typography.subtitle2,
                color = MaterialTheme.colors.primary,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(stringResource(R.string.rule_enabled_count, group.enabledCount, group.entries.size),
                style = MaterialTheme.typography.caption, color = secondary)
        }
        if (hint != null) Text(hint, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.caption,
            color = secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun RuleThumbnail(rule: Rule, image: ImageBitmap?) {
    val tint = MaterialTheme.colors.onSurface
    Box(Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)).background(tint.copy(alpha = 0.06f)),
        contentAlignment = Alignment.Center) {
        if (image != null) Image(image, null, Modifier.fillMaxSize())
        else Icon(ruleIcon(rule), null, tint = tint.copy(alpha = 0.55f))
    }
}

internal fun ruleIcon(rule: Rule) = when {
    rule is Rule.WindowRule -> Icons.Default.Close
    rule is Rule.ElementRule && rule.operation() is Rule.Modify -> Icons.Default.Edit
    else -> Icons.Default.Info
}

@Composable
private fun RuleRow(entry: Entry, model: ManagerModel, onOpenRule: (String) -> Unit) {
    val rule = entry.rule()
    val title = ruleTitle(rule)
    val tint = MaterialTheme.colors.onSurface
    Row(Modifier.fillMaxWidth().clickable { onOpenRule(rule.id()) }.heightIn(min = 72.dp)
        .padding(start = 12.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        RuleThumbnail(rule, rememberRuleThumbnail(entry))
        Column(Modifier.weight(1f).padding(start = 12.dp, end = 6.dp)) {
            Text(title, style = MaterialTheme.typography.subtitle1, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(ruleActionSummary(rule), Modifier.padding(top = 2.dp), style = MaterialTheme.typography.body2,
                color = tint.copy(alpha = 0.68f), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        val label = stringResource(R.string.rule_enabled)
        Switch(entry.enabled(), { model.change(entry, it) },
            modifier = Modifier.semantics { contentDescription = "$label · $title" }, enabled = !model.saving)
    }
}
