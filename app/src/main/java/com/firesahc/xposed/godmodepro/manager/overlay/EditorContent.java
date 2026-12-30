package com.firesahc.xposed.godmodepro.manager.overlay;

import android.content.Context;
import android.os.Bundle;
import android.text.TextUtils;
import android.widget.Button;
import android.widget.TextView;

import com.firesahc.xposed.godmodepro.R;
import com.firesahc.xposed.godmodepro.databinding.EditorPropertyBinding;
import com.firesahc.xposed.godmodepro.databinding.EditorToolbarBinding;

import static com.firesahc.xposed.godmodepro.manager.overlay.EditorWindow.enable;
import static com.firesahc.xposed.godmodepro.manager.overlay.EditorWindow.show;

/** Render observations and rule settings separately, without keeping selection state. */
final class EditorContent {
    private final Context context;
    private final EditorToolbarBinding ui;

    EditorContent(EditorToolbarBinding ui) {
        this.ui = ui;
        context = ui.getRoot().getContext();
        prepareEntry(ui.filters.matchText);
        prepareEntry(ui.filters.matchDescription);
        prepareEntry(ui.recognition.beginEvidence);
    }

    private void prepareEntry(EditorPropertyBinding row) {
        row.getRoot().setMinimumHeight(Math.round(48 * context.getResources().getDisplayMetrics().density));
        row.getRoot().setBackgroundResource(R.drawable.bg_editor_button);
        row.getRoot().setFocusable(true);
        row.propertyState.setCompoundDrawableTintList(context.getColorStateList(R.color.tool_text));
    }

    private void property(EditorPropertyBinding row, int name, String status, String value, boolean accent) {
        row.propertyName.setText(name);
        row.propertyState.setText(status);
        row.propertyState.setTextColor(context.getColor(accent ? R.color.tool_primary : R.color.tool_secondary));
        optional(row.propertyValue, value);
    }

    private static void optional(TextView view, String value) {
        show(view, !TextUtils.isEmpty(value));
        view.setText(value);
    }

    private void entry(EditorPropertyBinding row, int name, int status, String value, boolean enabled, boolean accent) {
        property(row, name, context.getString(status), value, enabled && accent);
        row.getRoot().setEnabled(enabled);
        row.propertyName.setEnabled(enabled);
        row.propertyState.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, enabled ? R.drawable.ic_tool_next : 0, 0);
    }

    void primary(Button button, boolean primary) {
        if (Boolean.valueOf(primary).equals(button.getTag())) return;
        button.setTag(primary);
        button.setBackgroundResource(primary ? R.drawable.bg_tool_primary : R.drawable.bg_editor_button);
        button.setTextColor(context.getColorStateList(primary ? R.color.tool_primary_text : R.color.tool_text));
    }

    void renderWindow(Bundle state, EditorPages.Recognition mode) {
        boolean windows = mode == EditorPages.Recognition.EDIT;
        ui.windowPrev.setEnabled(state.getInt("windowIndex") > 0);
        ui.windowNext.setEnabled(state.getInt("windowIndex") + 1 < state.getInt("windowCount"));
        String kind = context.getString(switch (state.getString("windowKind", "")) {
            case "DIALOG" -> R.string.dialog_kind;
            case "POPUP" -> R.string.popup_kind;
            default -> R.string.page_kind;
        });
        ui.windowPosition.setText(context.getString(R.string.window_index, kind,
                state.getInt("windowIndex") + 1, state.getInt("windowCount")));
        String title = state.getString("windowTitle");
        String host = state.getString("host", "");
        String label = TextUtils.isEmpty(title) ? host.substring(Math.max(host.lastIndexOf('/'), host.lastIndexOf('.')) + 1) : title;
        if (label.isEmpty()) label = context.getString(R.string.window_unnamed);
        if (state.getInt("windowCount") == 1) label = context.getString(R.string.condition_label, kind, label);
        boolean feedback = windows && !TextUtils.isEmpty(state.getString("message"));
        ui.windowLabel.setMaxLines(feedback ? Integer.MAX_VALUE : 2);
        ui.windowLabel.setEllipsize(feedback ? null : TextUtils.TruncateAt.END);
        ui.windowLabel.setText(feedback ? state.getString("message") : label);
        ui.windowLabel.setTextColor(context.getColor(feedback && EditorFeedback.warning(state)
                ? R.color.tool_warning : R.color.tool_on_surface));
        boolean ready = state.getBoolean("windowReady");
        boolean invalid = state.getBoolean("evidenceInvalid");
        boolean canEnter = mode.canEnter(ready, invalid);
        boolean canClose = state.getBoolean("canClose");
        show(ui.whole, canClose);
        ui.whole.setEnabled(canEnter && canClose);
        ui.enterElements.setEnabled(canEnter);
        renderRecognition(state, windows, kind, host, ready, invalid);
    }

    private void renderRecognition(Bundle state, boolean windows, String kind, String host, boolean ready, boolean invalid) {
        var recognition = ui.recognition;
        show(recognition.scopeHint, windows);
        recognition.scopeHint.setText(invalid ? R.string.editor_evidence_invalid
                : !state.containsKey("windowReady") ? R.string.editor_window_reload
                : ready ? R.string.editor_window_scope : R.string.editor_window_pending);
        recognition.scopeHint.setTextColor(context.getColor(invalid || !ready ? R.color.tool_warning : R.color.tool_secondary));
        show(recognition.hintDivider, !windows);
        property(recognition.kind, R.string.editor_window_kind, kind, null, false);
        property(recognition.host, R.string.window_host, null, host.substring(host.lastIndexOf('/') + 1), false);
        String owner = state.getString("owner");
        show(recognition.owner.getRoot(), !TextUtils.isEmpty(owner));
        property(recognition.owner, R.string.editor_window_owner, null, owner, false);
        String match = state.getString("matchedTitle");
        show(recognition.title.getRoot(), !"ACTIVITY".equals(state.getString("windowKind")));
        int titleMode = match != null ? R.string.mode_exact : ready ? R.string.editor_unused : R.string.condition_unavailable;
        property(recognition.title, R.string.editor_window_title, context.getString(titleMode), match, match != null);
        boolean pinned = state.getBoolean("evidence");
        String evidence = pinned ? state.getString("evidenceLabel") : null;
        show(recognition.evidenceSummary.getRoot(), !windows);
        show(recognition.beginEvidence.getRoot(), windows);
        show(recognition.clearEvidence, windows && (pinned || invalid));
        if (windows) {
            entry(recognition.beginEvidence, R.string.editor_evidence,
                    pinned || invalid ? R.string.change_evidence : R.string.set_evidence, evidence,
                    (ready || invalid) && !state.getBoolean("previewing") && !state.getBoolean("browsing"), true);
        } else {
            property(recognition.evidenceSummary, R.string.editor_evidence,
                    pinned ? null : context.getString(R.string.editor_unused), evidence, false);
        }
    }

    void renderElement(Bundle state) {
        String type = state.getString("elementClass");
        String label = TextUtils.isEmpty(type) ? state.getString("element", "") : type.substring(type.lastIndexOf('.') + 1);
        String resource = state.getString("elementResource");
        if (!TextUtils.isEmpty(resource)) label = context.getString(R.string.condition_label, label,
                resource.substring(resource.lastIndexOf('/') + 1));
        ui.navigator.elementLabel.setText(label);
        String content = state.getString("elementText");
        if (TextUtils.isEmpty(content)) content = state.getString("elementDescription");
        ui.navigator.elementContent.setText(TextUtils.isEmpty(content) ? context.getString(R.string.no_element_content) : content);
    }

    void renderDetails(Bundle state) {
        detail(ui.details.detailType, R.string.element_type, state.getString("elementClass"));
        detail(ui.details.detailResource, R.string.editor_resource, state.getString("elementResource"));
        detail(ui.details.detailText, R.string.element_text, state.getString("elementText"));
        detail(ui.details.detailDescription, R.string.element_description, state.getString("elementDescription"));
        property(ui.details.detailPosition, R.string.editor_position, context.getString(R.string.element_index,
                state.getInt("position") + 1, state.getInt("total")), null, true);
    }

    private void detail(EditorPropertyBinding row, int name, String value) {
        property(row, name, null, TextUtils.isEmpty(value) ? context.getString(R.string.editor_empty) : value, false);
    }

    void renderConditions(Bundle state, boolean enabled) {
        var filters = ui.filters;
        enable(filters.getRoot(), enabled);
        String type = state.getString("ruleClass");
        String resource = state.getString("ruleResource");
        show(filters.noRule, TextUtils.isEmpty(type));
        show(filters.autoClass.getRoot(), !TextUtils.isEmpty(type));
        show(filters.autoResource.getRoot(), !TextUtils.isEmpty(resource));
        String automatic = context.getString(R.string.editor_auto);
        property(filters.autoClass, R.string.element_type, automatic, type, true);
        property(filters.autoResource, R.string.editor_resource, automatic, resource, true);
        optional(filters.listStructure, state.getString("ruleList"));
        boolean feed = EditorRange.feed(state.getString("selectionMode"));
        filters.filtersTitle.setText(feed ? R.string.range_anchor : R.string.editor_element_filters);
        filters.matchPath.setText(feed ? R.string.relative_path : R.string.absolute_path);
        filters.matchParentType.setChecked(state.getBoolean("parent"));
        filters.matchPath.setChecked(state.getBoolean("path"));
        optional(filters.parentValue, state.getString("ruleParent"));
        optional(filters.pathValue, state.getString("rulePath"));
        showCondition(state, filters.matchText, "text", R.string.element_text, enabled);
        showCondition(state, filters.matchDescription, "description", R.string.element_description, enabled);
    }

    private void showCondition(Bundle state, EditorPropertyBinding row, String key, int label, boolean enabled) {
        boolean active = !state.getString(key + "Mode", "").isEmpty();
        entry(row, label, conditionLabel(state, key), active ? state.getString(key + "Value") : null,
                enabled && (active || state.getString(key) != null), active);
    }

    static int conditionLabel(Bundle state, String key) {
        return switch (state.getString(key + "Mode", "")) {
            case "EXACT" -> R.string.mode_exact;
            case "CONTAINS" -> R.string.mode_contains;
            case "PREFIX" -> R.string.mode_prefix;
            case "SUFFIX" -> R.string.mode_suffix;
            default -> state.getString(key) == null ? R.string.condition_unavailable : R.string.condition_ignored;
        };
    }
}
