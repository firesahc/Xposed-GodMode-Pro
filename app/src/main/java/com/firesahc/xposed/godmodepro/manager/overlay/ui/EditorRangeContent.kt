package com.firesahc.xposed.godmodepro.manager.overlay

import android.os.Bundle
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.firesahc.xposed.godmodepro.R

/** Selected values always follow the acknowledged target response. */
@Composable
internal fun MatchRange(state: Bundle, enabled: Boolean, onSelect: (String) -> Unit) {
    val mode = state.getString("selectionMode")
    val availability = state.getString("feedAvailability")
    val available = availability == "AVAILABLE"
    val feed = EditorRange.feed(mode)
    val root = mode == EditorRange.ROOT
    RangeChoices {
        Choice(R.string.match_unique, !feed, enabled) { onSelect(EditorRange.UNIQUE) }
        Choice(R.string.match_feed, feed, enabled && available) { onSelect(EditorRange.ELEMENT) }
    }
    ConditionNote(stringResource(when {
        !available -> unavailable(availability)
        !feed -> R.string.range_window_unique
        root -> R.string.range_feed_root
        else -> R.string.range_feed_element
    }))
    if (!feed || !available) return

    ToolHeading(stringResource(R.string.feed_operation_target))
    RangeChoices {
        Choice(R.string.feed_element, !root, enabled) { onSelect(EditorRange.ELEMENT) }
        Choice(R.string.feed_card, root, enabled) { onSelect(EditorRange.ROOT) }
    }
    val eligible = state.getInt("eligibleItemCount")
    if (root && state.getBoolean("located") && eligible > 0 && eligible == state.getInt("targetCount")) {
        ConditionNote(stringResource(R.string.range_all_cards), warning = true)
    }
    ToolDivider()
    val type = state.getString("itemRootClass").orEmpty().substringAfterLast('.')
    ConditionNote(stringResource(R.string.range_sample_card, type, state.getInt("viewType")))
    val label = state.getString("elementText").takeUnless { it.isNullOrEmpty() }
        ?: state.getString("elementResource")?.substringAfterLast('/')
    ConditionNote(stringResource(R.string.range_sample_element,
        describe(state.getString("elementClass"), label)), maxLines = 2)
    RangeCondition(state, "text", R.string.element_text)
    RangeCondition(state, "description", R.string.element_description)
    ConditionNote(stringResource(R.string.range_sample_list, describe(state.getString("containerClass"),
        state.getString("containerResource")?.substringAfterLast('/'))))
    ConditionNote(stringResource(R.string.range_card_counts, state.getInt("attachedItemCount"), eligible))
}

@Composable
internal fun ConditionNote(text: String, warning: Boolean = false, maxLines: Int = Int.MAX_VALUE) {
    Text(text, Modifier.padding(horizontal = 8.dp, vertical = 4.dp), fontSize = 13.sp,
        color = colorResource(if (warning) R.color.tool_warning else R.color.tool_secondary),
        maxLines = maxLines, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun RangeChoices(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp)
        .background(colorResource(R.color.tool_selected), RoundedCornerShape(12.dp))
        .selectableGroup().padding(2.dp), content = content)
}

@Composable
private fun RowScope.Choice(label: Int, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val background = when {
        !selected -> Color.Transparent
        enabled -> colorResource(R.color.tool_primary)
        else -> colorResource(R.color.tool_divider)
    }
    val foreground = when {
        !enabled -> R.color.tool_disabled
        selected -> R.color.tool_on_primary
        else -> R.color.tool_on_surface
    }
    Box(Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(background)
        .selectable(selected, enabled, Role.RadioButton) { if (!selected) onClick() }
        .heightIn(min = 48.dp).padding(4.dp), contentAlignment = Alignment.Center) {
        Text(stringResource(label), fontSize = 14.sp, color = colorResource(foreground),
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal)
    }
}

@Composable
private fun RangeCondition(state: Bundle, key: String, label: Int) {
    val value = state.getString(key + "Value") ?: return
    ConditionNote(stringResource(R.string.range_condition, stringResource(label),
        stringResource(conditionLabel(state, key)), value), maxLines = 2)
}

@Composable
private fun describe(type: String?, label: String?): String {
    val name = type.orEmpty().substringAfterLast('.')
    return if (label.isNullOrEmpty()) name else stringResource(R.string.condition_label, name, label)
}

private fun unavailable(reason: String?) = when (reason) {
    "NOT_IN_LIST" -> R.string.range_no_list
    "CONTAINER_AMBIGUOUS" -> R.string.range_duplicate_list
    "BINDING_UNKNOWN" -> R.string.range_unknown_binding
    "STALE" -> R.string.range_stale
    "INCOMPLETE" -> R.string.range_incomplete
    "ROOT_SELECTED" -> R.string.range_root_selected
    else -> R.string.range_unavailable
}
