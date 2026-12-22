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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.firesahc.xposed.godmodepro.R
import com.firesahc.xposed.godmodepro.storage.RuleManager.Entry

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
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 5.dp)
        .clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colors.surface)) {
        Row(Modifier.fillMaxWidth().clickable(onClick = onOpenApp).heightIn(min = 48.dp)
            .padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            group.icon?.let { Image(it, null, Modifier.padding(end = 8.dp).size(22.dp)) }
            Text(group.label, Modifier.weight(1f), fontSize = 14.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (enabled == total) stringResource(R.string.rule_count, total)
                else stringResource(R.string.rule_enabled_count, enabled, total),
                Modifier.padding(start = 8.dp), fontSize = 12.sp, color = secondary)
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp), tint = secondary)
        }
        LazyRow(contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp)) {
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
    val shape = RoundedCornerShape(6.dp)
    val tint = MaterialTheme.colors.onSurface
    val disabled = stringResource(R.string.rule_disabled)
    val width = if (preview == null) 120.dp else
        (64f * preview.width / preview.height).coerceIn(64f, 160f).dp
    Box(Modifier.size(width, 64.dp).clip(shape)
        .background(tint.copy(alpha = 0.045f))
        .border(1.dp, if (preview == null) tint.copy(alpha = 0.12f)
            else Color.Red.copy(alpha = if (entry.enabled()) 0.72f else 0.32f), shape)
        .combinedClickable(onClick = onClick, onLongClickLabel = stringResource(R.string.delete_rule),
            onLongClick = onLongClick)
        .semantics { if (!entry.enabled()) stateDescription = disabled }) {
        val content = Modifier.fillMaxSize().alpha(if (entry.enabled()) 1f else 0.5f)
        if (preview != null) {
            Image(preview, rule.label(), content)
        } else {
            val label = if (rule.closesWindow()) rule.window().title()
                else rule.element().text().ifBlank { rule.element().resource().substringAfterLast('/') }
            Column(content.padding(horizontal = 8.dp), verticalArrangement = Arrangement.Center) {
                Text(if (rule.closesWindow()) kind(entry) else stringResource(R.string.hide_element),
                    style = MaterialTheme.typography.caption, color = tint.copy(alpha = 0.7f),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(label, style = MaterialTheme.typography.body2, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
        }
        if (!entry.enabled()) {
            Text(disabled, Modifier.align(Alignment.TopEnd).background(Color.Black.copy(alpha = 0.72f))
                .padding(horizontal = 4.dp), color = Color.White, fontSize = 10.sp, maxLines = 1)
        }
    }
}
