package com.firesahc.xposed.godmodepro.manager.overlay

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.firesahc.xposed.godmodepro.R

@Composable
internal fun ToolButton(
    text: String, modifier: Modifier = Modifier, enabled: Boolean = true,
    primary: Boolean = false, selected: Boolean = false, onClick: () -> Unit
) {
    val bg = when {
        primary && enabled -> MaterialTheme.colors.primary
        primary -> colorResource(R.color.tool_divider)
        selected -> colorResource(R.color.tool_selected)
        else -> Color.Transparent
    }
    val fg = when {
        !enabled -> colorResource(R.color.tool_disabled)
        primary -> MaterialTheme.colors.onPrimary
        selected -> MaterialTheme.colors.primary
        else -> MaterialTheme.colors.onSurface
    }
    Box(modifier.heightIn(min = 48.dp).padding(horizontal = 2.dp).clip(RoundedCornerShape(10.dp))
        .clickable(enabled, role = Role.Button, onClick = onClick)
        .semantics { if (selected) this.selected = true }, contentAlignment = Alignment.Center) {
        Box(Modifier.matchParentSize().padding(vertical = 4.dp).background(bg, RoundedCornerShape(10.dp)))
        Text(text, Modifier.padding(horizontal = 4.dp, vertical = 8.dp), color = fg, fontSize = 14.sp,
            fontWeight = if (primary || selected) FontWeight.Medium else FontWeight.Normal)
    }
}

@Composable
internal fun ToolDivider() {
    Divider(color = colorResource(R.color.tool_divider))
}

@Composable
internal fun ToolHeading(text: String) {
    Text(text, Modifier.padding(horizontal = 8.dp, vertical = 6.dp).semantics { heading() },
        color = MaterialTheme.colors.primary, fontWeight = FontWeight.Medium, fontSize = 13.sp)
}
