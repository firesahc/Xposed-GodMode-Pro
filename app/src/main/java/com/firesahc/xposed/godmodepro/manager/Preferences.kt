package com.firesahc.xposed.godmodepro.manager

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.firesahc.xposed.godmodepro.R

@Composable
internal fun GroupDivider() {
    Divider(Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        color = MaterialTheme.colors.onSurface.copy(alpha = 0.10f))
}

@Composable
internal fun NavigationPreference(
    title: String,
    summary: String? = null,
    status: String? = null,
    onClick: () -> Unit
) {
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick)
        .heightIn(min = 52.dp).padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title)
            if (summary != null) Summary(summary)
        }
        if (status != null) Summary(status)
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null,
            Modifier.padding(start = 4.dp).size(20.dp), tint = MaterialTheme.colors.onSurface.copy(alpha = 0.6f))
    }
}

@Composable
internal fun EditorPermission(enabled: Boolean, overlay: Boolean, shortcut: Boolean, onChange: (Boolean) -> Unit) {
    val summary = when {
        !enabled -> R.string.master_off
        !overlay -> R.string.master_overlay
        shortcut -> R.string.master_shortcut
        else -> R.string.master_tile
    }
    Toggle(stringResource(R.string.master), enabled, summary = stringResource(summary), onChange = onChange)
}

@Composable
fun Section(title: String) {
    Text(title, Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 6.dp)
        .semantics { heading() }, color = MaterialTheme.colors.primary, style = MaterialTheme.typography.subtitle2,
        fontWeight = FontWeight.SemiBold)
}

@Composable
fun Preference(title: String, summary: String? = null, onClick: (() -> Unit)? = null) {
    val action = if (onClick == null) Modifier else Modifier.clickable(onClick = onClick)
    Column(Modifier.fillMaxWidth().then(action).heightIn(min = 52.dp)
        .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)) {
        Text(title, fontSize = 16.sp)
        if (!summary.isNullOrBlank()) Summary(summary)
    }
}

@Composable
fun Summary(text: String) {
    Text(text, color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f),
        style = MaterialTheme.typography.body2)
}

@Composable
fun Toggle(title: String, checked: Boolean, enabled: Boolean = true, summary: String? = null, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 54.dp)
        .toggleable(checked, enabled, Role.Switch, onChange)
        .padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, color = MaterialTheme.colors.onSurface.copy(
                alpha = if (enabled) 1f else ContentAlpha.disabled))
            if (summary != null) Summary(summary)
        }
        Switch(checked, onCheckedChange = null, enabled = enabled)
    }
}
