package com.firesahc.xposed.godmodepro.manager.overlay

import android.content.Context
import android.os.Bundle
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Icon
import androidx.compose.material.IconButton
import androidx.compose.material.Switch
import androidx.compose.material.SwitchDefaults
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.firesahc.xposed.godmodepro.R
import com.firesahc.xposed.godmodepro.ipc.CommitReceipt
import com.firesahc.xposed.godmodepro.rule.Rule
import com.firesahc.xposed.godmodepro.manager.overlay.EditorPages.Recognition

@Composable
private fun Property(
    name: Int, status: String? = null, value: String? = null, accent: Boolean = false,
    maxLines: Int = Int.MAX_VALUE, enabled: Boolean = true, slot: Int? = null, onClick: (() -> Unit)? = null
) {
    val action = if (onClick == null) Modifier.heightIn(min = 36.dp)
    else Modifier.clip(RoundedCornerShape(10.dp)).clickable(enabled = enabled, onClick = onClick)
        .heightIn(min = 48.dp)
    Column(Modifier.fillMaxWidth().then(action).padding(horizontal = 8.dp, vertical = 5.dp),
        verticalArrangement = Arrangement.Center) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (slot == null) stringResource(name) else stringResource(name, slot), Modifier.weight(1f), fontSize = 14.sp,
                color = colorResource(if (enabled) R.color.tool_on_surface else R.color.tool_disabled))
            if (!status.isNullOrEmpty()) Text(status, fontSize = 13.sp,
                color = colorResource(when {
                    !enabled -> R.color.tool_disabled
                    accent -> R.color.tool_primary
                    else -> R.color.tool_secondary
                }))
            if (onClick != null && enabled) NextArrow()
        }
        if (!value.isNullOrEmpty()) Text(value, Modifier.padding(top = 2.dp), fontSize = 13.sp,
            maxLines = maxLines, overflow = TextOverflow.Ellipsis, color = colorResource(R.color.tool_secondary))
    }
}

@Composable
private fun NextArrow() {
    Icon(painterResource(R.drawable.ic_tool_next), null, Modifier.size(18.dp),
        tint = colorResource(R.color.tool_secondary))
}

@Composable
private fun Detail(name: Int, value: String?) {
    Property(name, value = if (value.isNullOrEmpty()) stringResource(R.string.editor_empty) else value)
}

internal fun elementSummary(context: Context, state: Bundle): Pair<String, String> {
    val type = state.getString("elementClass")
    val label = if (type.isNullOrEmpty()) state.getString("element").orEmpty() else type.substringAfterLast('.')
    val resource = state.getString("elementResource")
    val name = if (resource.isNullOrEmpty()) label
        else context.getString(R.string.condition_label, label, resource.substringAfterLast('/'))
    val text = state.getString("elementText").takeUnless { it.isNullOrEmpty() } ?: state.getString("elementDescription")
    return name to if (text.isNullOrEmpty()) context.getString(R.string.no_element_content) else text
}

internal fun Bundle.invalidWindowFeature() = getBoolean("evidenceInvalid") || getBoolean("evidence2Invalid")

internal fun windowFeedback(context: Context, state: Bundle, mode: Recognition): Pair<String, Boolean> {
    val message = state.getString("message").orEmpty()
    val invalid = state.invalidWindowFeature()
    if (invalid || !state.getBoolean("windowReady")) {
        val hint = when {
            invalid -> R.string.editor_evidence_invalid
            !state.containsKey("windowReady") -> R.string.editor_window_reload
            else -> R.string.editor_window_pending
        }
        // Keep confirmed, rejected and unknown receipts alongside the new observation.
        val hasReceipt = EditorFeedback.hasReceipt(state.getString(CommitReceipt.STATUS)) && message.isNotEmpty()
        return (if (hasReceipt) message + " · " else "") + context.getString(hint) to true
    }
    val feedback = when {
        message.isNotEmpty() -> message
        mode == Recognition.SUMMARY ->
            context.getString(if (state.getBoolean("canSave")) R.string.whole_hint else R.string.window_required)
        mode == Recognition.EDIT && state.getBoolean("canClose") && !state.getBoolean("canDismiss") ->
            context.getString(if (state.getInt("evidenceCount") < Rule.WindowSelector.MAX_FEATURES)
                R.string.editor_evidence_missing else R.string.editor_evidence_insufficient)
        else -> ""
    }
    return feedback to EditorFeedback.warning(state)
}

@Composable
internal fun WindowRecognition(
    state: Bundle, mode: Recognition, enabled: Boolean, onDetails: () -> Unit, onCommand: (String) -> Unit
) {
    if (mode == Recognition.HIDDEN) return
    val details = mode == Recognition.DETAILS
    val type = state.getString("windowKind")
    val activity = type == "ACTIVITY"
    val kind = stringResource(when (type) {
        "DIALOG" -> R.string.dialog_kind
        "POPUP" -> R.string.popup_kind
        else -> R.string.page_kind
    })
    val host = state.getString("host").orEmpty().substringAfterLast('/')
    val owner = state.getString("owner")
    val features = state.getInt("evidenceCount")
    val caption = if (activity) kind else stringResource(R.string.condition_label, kind, host.substringAfterLast('.'))
    if (!details) {
        val name = if (activity) host else owner
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onDetails).heightIn(min = 48.dp)
            .padding(horizontal = 8.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (name.isNullOrEmpty()) kind else name.substringAfterLast('.'),
                    fontSize = 15.sp, fontWeight = FontWeight.Medium, color = colorResource(R.color.tool_on_surface),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(caption, color = colorResource(R.color.tool_secondary),
                    fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            NextArrow()
        }
        val count = state.getInt("windowCount")
        if (mode == Recognition.EDIT && count > 1) {
            val index = state.getInt("windowIndex")
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                WindowArrow(R.drawable.ic_tool_prev, R.string.previous_window, enabled && index > 0) {
                    onCommand("windowPrev")
                }
                Text(stringResource(R.string.window_index, index + 1, count), Modifier.weight(1f),
                    fontSize = 13.sp, textAlign = TextAlign.Center, color = colorResource(R.color.tool_secondary))
                WindowArrow(R.drawable.ic_tool_next, R.string.next_window, enabled && index + 1 < count) {
                    onCommand("windowNext")
                }
            }
        }
        ToolDivider()
    }
    if (mode != Recognition.EDIT) {
        ToolHeading(stringResource(if (details) R.string.editor_window_info else R.string.editor_window_conditions))
        if (details) Detail(R.string.editor_window_kind, kind) else Property(R.string.editor_window_kind, kind)
        Detail(R.string.window_host, if (details) host else host.substringAfterLast('.'))
        if (details && !owner.isNullOrEmpty()) Detail(R.string.editor_window_owner, owner)
    }
    if (!activity && features == 0) ConditionNote(stringResource(R.string.rule_all_similar))
    if (features == Rule.WindowSelector.MAX_FEATURES) ConditionNote(stringResource(R.string.rule_feature_and))
    val slots = if (mode == Recognition.EDIT && features < Rule.WindowSelector.MAX_FEATURES) features + 1 else features
    repeat(slots) { slot -> WindowMarker(state, slot, mode, enabled, onCommand) }
}

@Composable
private fun WindowArrow(icon: Int, description: Int, enabled: Boolean, onClick: () -> Unit) {
    IconButton(onClick, Modifier.size(48.dp), enabled = enabled) {
        Icon(painterResource(icon), stringResource(description),
            tint = colorResource(if (enabled) R.color.tool_on_surface else R.color.tool_disabled))
    }
}

private fun evidenceAction(invalid: Boolean, pinned: Boolean) = when {
    invalid -> R.string.editor_evidence_reselect
    pinned -> R.string.change_evidence
    else -> R.string.set_evidence
}

@Composable
private fun WindowMarker(state: Bundle, slot: Int, mode: Recognition, enabled: Boolean, onCommand: (String) -> Unit) {
    val prefix = if (slot == 0) "evidence" else "evidence2"
    val invalid = state.getBoolean(prefix + "Invalid")
    val pinned = state.getBoolean(prefix) && !invalid
    val type = state.getString(prefix + "Class")
    val hasChild = pinned && !state.getString(prefix + "DescendantClass").isNullOrEmpty()
    if (mode == Recognition.DETAILS && pinned && !type.isNullOrEmpty()) {
        MarkerDetails(state, prefix, stringResource(R.string.rule_feature_slot, slot + 1), R.string.absolute_path)
        if (hasChild) MarkerDetails(state, prefix + "Descendant", stringResource(R.string.window_marker_descendant),
            R.string.editor_descendant_path)
        return
    }
    val summary = when {
        !pinned -> null
        type.isNullOrEmpty() -> state.getString(prefix + "Label")
        else -> {
            val name = type.substringAfterLast('.')
            val resource = state.getString(prefix + "Resource")
            val label = if (resource.isNullOrEmpty()) name
                else stringResource(R.string.condition_label, name, resource.substringAfterLast('/'))
            val value = if (hasChild) stringResource(R.string.condition_label, stringResource(R.string.editor_descendant),
                state.getString(prefix + "DescendantLabel").orEmpty())
            else state.getString(prefix + "Text").takeUnless { it.isNullOrEmpty() } ?: state.getString(prefix + "Description")
            if (value.isNullOrEmpty()) label else "$label\n$value"
        }
    }
    if (mode == Recognition.EDIT) {
        val selectable = enabled && (state.getBoolean("windowReady") || state.invalidWindowFeature()) &&
            !state.getBoolean("previewing") && !state.getBoolean("browsing")
        Property(R.string.rule_feature_slot, stringResource(evidenceAction(invalid, pinned)), summary, slot = slot + 1,
            accent = true, maxLines = 2, enabled = selectable) { onCommand("beginEvidence:$slot") }
        if (pinned || invalid) ToolButton(stringResource(R.string.editor_clear_slot, slot + 1),
            Modifier.fillMaxWidth(), enabled = enabled) { onCommand("clearEvidence:$slot") }
    } else {
        val status = if (invalid) R.string.editor_evidence_stale else R.string.editor_evidence_none
        Property(R.string.rule_feature_slot, if (pinned) null else stringResource(status), summary, slot = slot + 1,
            maxLines = if (mode == Recognition.DETAILS) Int.MAX_VALUE else 2)
    }
}

@Composable
private fun MarkerDetails(state: Bundle, prefix: String, heading: String, pathLabel: Int) {
    ToolHeading(heading)
    Detail(R.string.element_type, state.getString(prefix + "Class"))
    val resource = state.getString(prefix + "Resource")
    if (!resource.isNullOrEmpty()) Detail(R.string.editor_resource, resource)
    MarkerCondition(state, prefix + "Text", R.string.element_text)
    MarkerCondition(state, prefix + "Description", R.string.element_description)
    val parent = state.getString(prefix + "Parent")
    if (!parent.isNullOrEmpty()) Detail(R.string.editor_parent, parent)
    val path = state.getString(prefix + "Path")
    if (!path.isNullOrEmpty()) Detail(pathLabel, path)
}

@Composable
private fun MarkerCondition(state: Bundle, key: String, label: Int) {
    val value = state.getString(key)
    if (!value.isNullOrEmpty()) Property(label, stringResource(conditionLabel(state, key)), value, accent = true)
}

@Composable
internal fun ElementDetails(state: Bundle) {
    Property(R.string.editor_position,
        stringResource(R.string.element_index, state.getInt("position") + 1, state.getInt("total")), accent = true)
    ToolDivider()
    Detail(R.string.element_type, state.getString("elementClass"))
    Detail(R.string.editor_resource, state.getString("elementResource"))
    Detail(R.string.element_text, state.getString("elementText"))
    Detail(R.string.element_description, state.getString("elementDescription"))
}

@Composable
internal fun MatchConditions(
    state: Bundle, enabled: Boolean, onCandidate: (String) -> Unit,
    onInput: (String) -> Unit, onToggle: (String, Boolean) -> Unit
) {
    val evidence = state.getString("page") == "evidence"
    val descendant = evidence && state.getBoolean("choosingDescendant")
    val feed = !evidence && EditorRange.feed(state.getString("selectionMode"))
    ToolHeading(stringResource(when {
        descendant -> R.string.editor_descendant
        evidence -> R.string.editor_evidence
        feed -> R.string.range_anchor
        else -> R.string.editor_element_filters
    }))
    val type = state.getString("ruleClass")
    val resource = state.getString("ruleResource")
    val automatic = stringResource(R.string.editor_auto)
    if (type.isNullOrEmpty()) ConditionNote(stringResource(R.string.no_element_rule))
    else Property(R.string.element_type, automatic, type, accent = true)
    if (!resource.isNullOrEmpty()) Property(R.string.editor_resource, automatic, resource, accent = true)
    val list = state.getString("ruleList")
    if (!list.isNullOrEmpty()) ConditionNote(list)
    ConditionEntry(state, "text", R.string.element_text, enabled, onInput)
    ConditionEntry(state, "description", R.string.element_description, enabled, onInput)
    if (!evidence || state.getString("evidenceRole") == "WINDOW_ELEMENT") {
        val available = state.getBoolean("canChooseDescendant")
        val invalid = state.getBoolean("descendantInvalid")
        val pinned = state.getBoolean("descendant") || invalid
        if (available || pinned) {
            val summary = if (invalid) stringResource(R.string.editor_evidence_stale) else state.getString("descendantLabel")
            Property(R.string.editor_descendant, stringResource(evidenceAction(invalid, pinned)), summary,
                accent = true, enabled = enabled && available) { onCandidate("beginDescendant") }
            if (pinned) ToolButton(stringResource(R.string.unset_evidence), Modifier.fillMaxWidth(), enabled = enabled) {
                onCandidate("clearDescendant")
            }
        }
    }
    ConditionSwitch(R.string.editor_parent, state.getString("ruleParent"), state.getBoolean("parent"), enabled) {
        onToggle("parent", it)
    }
    val path = when {
        descendant -> R.string.editor_descendant_path
        feed -> R.string.relative_path
        else -> R.string.absolute_path
    }
    ConditionSwitch(path, state.getString("rulePath"), state.getBoolean("path"), enabled) { onToggle("path", it) }
}

@Composable
private fun ConditionEntry(state: Bundle, key: String, label: Int, enabled: Boolean, onInput: (String) -> Unit) {
    val active = !state.getString(key + "Mode").isNullOrEmpty()
    Property(label, stringResource(conditionLabel(state, key)), if (active) state.getString(key + "Value") else null,
        accent = active, enabled = enabled && (active || state.getString(key) != null)) { onInput(key) }
}

@Composable
private fun ConditionSwitch(label: Int, value: String?, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
        .toggleable(checked, enabled, Role.Switch, onChange).heightIn(min = 48.dp)
        .padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(label), fontSize = 14.sp,
                color = colorResource(if (enabled) R.color.tool_on_surface else R.color.tool_disabled))
            if (!value.isNullOrEmpty()) Text(value, fontSize = 13.sp, color = colorResource(R.color.tool_secondary))
        }
        Switch(checked, onCheckedChange = null, enabled = enabled,
            colors = SwitchDefaults.colors(checkedThumbColor = colorResource(R.color.tool_primary)))
    }
}

internal fun conditionLabel(state: Bundle, key: String): Int = when (state.getString(key + "Mode")) {
    "EXACT" -> R.string.mode_exact
    "CONTAINS" -> R.string.mode_contains
    "PREFIX" -> R.string.mode_prefix
    "SUFFIX" -> R.string.mode_suffix
    else -> if (state.getString(key) == null) R.string.condition_unavailable else R.string.condition_ignored
}
