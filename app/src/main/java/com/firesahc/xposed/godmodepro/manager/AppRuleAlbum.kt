package com.firesahc.xposed.godmodepro.manager

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.firesahc.xposed.godmodepro.R
import com.firesahc.xposed.godmodepro.storage.RuleManager.Entry

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HomeHeading(title: String, summary: String? = null) {
    FlowRow(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 6.dp)
        .semantics(mergeDescendants = true) { heading() }, horizontalArrangement = Arrangement.SpaceBetween) {
        Text(title, Modifier.alignByBaseline().padding(end = 8.dp), color = MaterialTheme.colors.primary,
            style = MaterialTheme.typography.subtitle2)
        if (summary != null) Text(summary, Modifier.alignByBaseline(), style = MaterialTheme.typography.body2,
            color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f))
    }
}

@Composable
internal fun AppRuleAlbum(
    group: AppRules,
    model: ManagerModel,
    onOpenApp: () -> Unit,
    onOpenRule: (String) -> Unit
) {
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    val enabled = group.entries.count { it.enabled() }
    val total = group.entries.size
    val secondary = MaterialTheme.colors.onSurface.copy(alpha = 0.65f)
    Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        Row(Modifier.fillMaxWidth().clickable(onClick = onOpenApp).heightIn(min = 48.dp)
            .padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.padding(end = 8.dp).size(24.dp), contentAlignment = Alignment.Center) {
                val icon = group.icon
                if (icon != null) Image(icon, null, Modifier.fillMaxSize())
                else Box(Modifier.fillMaxSize().background(MaterialTheme.colors.primary.copy(alpha = .1f), RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center) {
                    Text(group.pkg.substringAfterLast('.').take(1).uppercase(), fontSize = 14.sp,
                        fontWeight = FontWeight.Medium, color = MaterialTheme.colors.primary)
                }
            }
            Text(group.label, Modifier.weight(1f), fontSize = 14.sp,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(if (enabled == total) stringResource(R.string.rule_count, total)
                else stringResource(R.string.rule_enabled_count, enabled, total),
                Modifier.padding(start = 8.dp), fontSize = 12.sp, color = secondary)
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(20.dp), tint = secondary)
        }
        LazyRow(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(group.entries, key = { it.rule().id() }) { entry ->
                AlbumCard(entry,
                    onClick = { onOpenRule(entry.rule().id()) },
                    onLongClick = { if (!model.saving) deleting = entry.rule().id() })
            }
        }
    }
    deleting?.let { id ->
        group.entries.find { it.rule().id() == id }?.let { entry ->
            DeleteRuleDialog(entry, model) { deleting = null }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AlbumCard(entry: Entry, onClick: () -> Unit, onLongClick: () -> Unit) {
    val preview = rememberRuleThumbnail(entry)
    val rule = entry.rule()
    val shape = RoundedCornerShape(10.dp)
    val tint = MaterialTheme.colors.onSurface
    val disabled = stringResource(R.string.rule_disabled)
    val width = if (preview == null) 120.dp else
        (64f * preview.width / preview.height).coerceIn(64f, 160f).dp
    Box(Modifier.size(width, 64.dp).clip(shape)
        .background(tint.copy(alpha = 0.045f))
        .border(1.dp, tint.copy(alpha = 0.10f), shape)
        .combinedClickable(onClick = onClick, onLongClickLabel = stringResource(R.string.delete_rule),
            onLongClick = onLongClick)
        .semantics { if (!entry.enabled()) stateDescription = disabled }) {
        val content = Modifier.fillMaxSize().alpha(if (entry.enabled()) 1f else 0.5f)
        if (preview != null) {
            Image(preview, rule.label(), content)
        } else {
            Column(content.padding(horizontal = 8.dp), verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(ruleIcon(rule), null, Modifier.size(16.dp), tint = MaterialTheme.colors.primary)
                    Text(if (!entry.enabled()) disabled else if (rule.closesWindow()) kind(entry) else rule.operationLabel(),
                        style = MaterialTheme.typography.caption, color = tint.copy(alpha = 0.7f),
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(rule.label(), style = MaterialTheme.typography.body2, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
        }
        if (!entry.enabled() && preview != null) {
            Text(disabled, Modifier.align(Alignment.TopEnd).padding(3.dp)
                .background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(6.dp))
                .padding(horizontal = 5.dp, vertical = 1.dp), color = Color.White, fontSize = 11.sp, maxLines = 1)
        }
    }
}
