package com.firesahc.xposed.godmodepro.manager

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun Section(title: String) {
    Text(title, Modifier.padding(start = 16.dp, top = 20.dp, bottom = 6.dp),
        color = MaterialTheme.colors.primary, style = MaterialTheme.typography.subtitle2)
}

@Composable
fun Preference(title: String, summary: String? = null, onClick: (() -> Unit)? = null) {
    val action = if (onClick == null) Modifier else Modifier.clickable(onClick = onClick)
    Column(Modifier.fillMaxWidth().then(action).heightIn(min = 52.dp)
        .padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.Center) {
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
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = MaterialTheme.colors.onSurface.copy(
                alpha = if (enabled) 1f else ContentAlpha.disabled))
            if (summary != null) Summary(summary)
        }
        Switch(checked, onCheckedChange = null, enabled = enabled)
    }
}
