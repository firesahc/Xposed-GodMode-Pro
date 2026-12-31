package com.firesahc.xposed.godmodepro.manager.overlay;

import android.content.Context;
import android.os.Bundle;
import android.text.TextUtils;
import android.widget.Button;
import android.widget.TextView;

import com.firesahc.xposed.godmodepro.R;
import com.firesahc.xposed.godmodepro.databinding.EditorMarkerDetailsBinding;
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
        prepareEntry(ui.filters.beginDescendant);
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
        var pane = ui.recognition;
        boolean windows = mode == EditorPages.Recognition.EDIT;
        boolean details = mode == EditorPages.Recognition.DETAILS;
        boolean ready = state.getBoolean("windowReady");
        boolean invalid = state.getBoolean("evidenceInvalid");
        boolean canClose = state.getBoolean("canClose");
        show(ui.whole, canClose);
        ui.whole.setEnabled(mode.canEnter(ready, invalid) && canClose);
        ui.enterElements.setEnabled(mode.canEnter(ready, invalid));

        String type = state.getString("windowKind", "");
        boolean activity = "ACTIVITY".equals(type);
        String kind = context.getString(switch (type) {
            case "DIALOG" -> R.string.dialog_kind;
            case "POPUP" -> R.string.popup_kind;
            default -> R.string.page_kind;
        });
        String host = state.getString("host", "");
        host = host.substring(host.lastIndexOf('/') + 1);
        String owner = state.getString("owner");
        String title = state.getString("matchedTitle");
        String titleState = state.getString("titleState", ready ? "UNUSED" : "UNAVAILABLE");
        int missing = switch (titleState) {
            case "UNUSED" -> R.string.window_unnamed;
            case "PENDING" -> R.string.editor_title_pending;
            default -> R.string.editor_title_unavailable;
        };
        show(pane.windowSummary, !details);
        show(pane.summaryDivider, !details);
        String name = activity ? host : owner;
        pane.windowName.setText(TextUtils.isEmpty(name) ? kind : shortClass(name));
        pane.windowCaption.setText(activity ? kind : title == null ? context.getString(missing) : title);
        int index = state.getInt("windowIndex"), count = state.getInt("windowCount");
        show(pane.windowBar, windows && count > 1);
        pane.windowPrev.setEnabled(index > 0);
        pane.windowNext.setEnabled(index + 1 < count);
        pane.windowPosition.setText(context.getString(R.string.window_index, index + 1, count));

        show(pane.windowConditions, !windows);
        if (!windows) {
            pane.heading.setText(details ? R.string.editor_window_info : R.string.editor_window_conditions);
            property(pane.kind, R.string.editor_window_kind, details ? null : kind, details ? kind : null, false);
            detail(pane.host, R.string.window_host, details ? host : shortClass(host));
            show(pane.owner.getRoot(), details && !TextUtils.isEmpty(owner));
            if (details) detail(pane.owner, R.string.editor_window_owner, owner);
            show(pane.title.getRoot(), !activity);
            int status = title != null ? R.string.mode_exact : ready ? R.string.editor_unused : R.string.condition_unavailable;
            String value = title == null ? context.getString(missing) : title;
            property(pane.title, R.string.editor_window_title, context.getString(status), details ? value : null, title != null);
        }
        renderMarker(state, windows, details, ready, invalid);
        renderWindowFeedback(state, mode, ready, invalid);
    }

    private static String shortClass(String name) {
        return name.substring(name.lastIndexOf('.') + 1);
    }

    private void renderMarker(Bundle state, boolean windows, boolean details, boolean ready, boolean invalid) {
        var pane = ui.recognition;
        boolean pinned = state.getBoolean("evidence") && !invalid;
        String type = state.getString("evidenceClass");
        String resource = state.getString("evidenceResource");
        String text = state.getString("evidenceText");
        String description = state.getString("evidenceDescription");
        boolean full = details && pinned && !TextUtils.isEmpty(type);
        boolean hasChild = pinned && !TextUtils.isEmpty(state.getString("evidenceDescendantClass"));
        show(pane.markerDetails.getRoot(), full);
        show(pane.childDetails.getRoot(), full && hasChild);
        show(pane.evidenceSummary.getRoot(), !windows && !full);
        show(pane.beginEvidence.getRoot(), windows);
        show(pane.clearEvidence, windows && (pinned || invalid));
        if (full) {
            markerDetails(pane.markerDetails, state, "evidence", R.string.editor_evidence, R.string.absolute_path);
            if (hasChild) markerDetails(pane.childDetails, state, "evidenceDescendant",
                    R.string.window_marker_descendant, R.string.editor_descendant_path);
            return;
        }
        String summary = pinned ? state.getString("evidenceLabel") : null;
        if (pinned && !TextUtils.isEmpty(type)) {
            summary = shortClass(type);
            if (!TextUtils.isEmpty(resource)) summary = context.getString(R.string.condition_label, summary,
                    resource.substring(resource.lastIndexOf('/') + 1));
            String value = TextUtils.isEmpty(text) ? description : text;
            if (hasChild) summary += "\n" + context.getString(R.string.condition_label,
                    context.getString(R.string.editor_descendant), state.getString("evidenceDescendantLabel"));
            else if (!TextUtils.isEmpty(value)) summary += "\n" + value;
        }
        var row = windows ? pane.beginEvidence : pane.evidenceSummary;
        row.propertyValue.setMaxLines(details ? Integer.MAX_VALUE : 2);
        row.propertyValue.setEllipsize(details ? null : TextUtils.TruncateAt.END);
        if (windows) {
            int action = invalid ? R.string.editor_evidence_reselect : pinned ? R.string.change_evidence : R.string.set_evidence;
            entry(row, R.string.editor_evidence, action, summary,
                    (ready || invalid) && !state.getBoolean("previewing") && !state.getBoolean("browsing"), true);
        } else {
            int status = invalid ? R.string.editor_evidence_stale : R.string.editor_evidence_none;
            property(row, R.string.editor_evidence, pinned ? null : context.getString(status), summary, false);
        }
    }

    private void markerDetails(EditorMarkerDetailsBinding pane, Bundle state, String prefix, int heading, int pathLabel) {
        pane.markerHeading.setText(heading);
        detail(pane.markerClass, R.string.element_type, state.getString(prefix + "Class"));
        String resource = state.getString(prefix + "Resource");
        show(pane.markerResource.getRoot(), !TextUtils.isEmpty(resource));
        detail(pane.markerResource, R.string.editor_resource, resource);
        markerCondition(pane.markerText, R.string.element_text, state, prefix + "Text");
        markerCondition(pane.markerDescription, R.string.element_description, state, prefix + "Description");
        String parent = state.getString(prefix + "Parent");
        String path = state.getString(prefix + "Path");
        show(pane.markerParent.getRoot(), !TextUtils.isEmpty(parent));
        show(pane.markerPath.getRoot(), !TextUtils.isEmpty(path));
        detail(pane.markerParent, R.string.editor_parent, parent);
        detail(pane.markerPath, pathLabel, path);
    }

    private void markerCondition(EditorPropertyBinding row, int name, Bundle state, String key) {
        String value = state.getString(key);
        show(row.getRoot(), !TextUtils.isEmpty(value));
        property(row, name, context.getString(conditionLabel(state, key)), value, true);
    }

    private void renderWindowFeedback(Bundle state, EditorPages.Recognition mode, boolean ready, boolean invalid) {
        String message = state.getString("message", "");
        boolean warning = EditorFeedback.warning(state);
        if (invalid || !ready) {
            int hint = invalid ? R.string.editor_evidence_invalid : !state.containsKey("windowReady")
                    ? R.string.editor_window_reload : R.string.editor_window_pending;
            // Keep a completed save or undo visible even if the next observation failed.
            boolean committed = message.startsWith("规则已保存") || message.startsWith("已撤销");
            message = (committed ? message + " · " : "") + context.getString(hint);
            warning = true;
        } else if (mode == EditorPages.Recognition.SUMMARY && message.isEmpty()) {
            message = context.getString(state.getBoolean("canSave") ? R.string.whole_hint : R.string.window_required);
        } else if (mode == EditorPages.Recognition.EDIT && message.isEmpty() && state.getBoolean("canClose")
                && state.getString("matchedTitle") == null && !state.getBoolean("evidence")) {
            message = context.getString(R.string.editor_evidence_missing);
        }
        ui.status.setText(message);
        ui.status.setTextColor(context.getColor(warning ? R.color.tool_warning : R.color.tool_secondary));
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
        boolean evidence = "evidence".equals(state.getString("page"));
        boolean descendant = evidence && state.getBoolean("choosingDescendant");
        boolean feed = !evidence && EditorRange.feed(state.getString("selectionMode"));
        filters.filtersTitle.setText(descendant ? R.string.editor_descendant : evidence ? R.string.editor_evidence
                : feed ? R.string.range_anchor : R.string.editor_element_filters);
        filters.matchPath.setText(descendant ? R.string.editor_descendant_path
                : feed ? R.string.relative_path : R.string.absolute_path);
        renderDescendant(state, !evidence || "WINDOW_ELEMENT".equals(state.getString("evidenceRole")), enabled);
        filters.matchParentType.setChecked(state.getBoolean("parent"));
        filters.matchPath.setChecked(state.getBoolean("path"));
        optional(filters.parentValue, state.getString("ruleParent"));
        optional(filters.pathValue, state.getString("rulePath"));
        showCondition(state, filters.matchText, "text", R.string.element_text, enabled);
        showCondition(state, filters.matchDescription, "description", R.string.element_description, enabled);
    }

    private void renderDescendant(Bundle state, boolean editingElement, boolean enabled) {
        var filters = ui.filters;
        boolean available = state.getBoolean("canChooseDescendant");
        boolean invalid = state.getBoolean("descendantInvalid");
        boolean pinned = state.getBoolean("descendant") || invalid;
        show(filters.beginDescendant.getRoot(), editingElement && (available || pinned));
        show(filters.clearDescendant, editingElement && pinned);
        int action = invalid ? R.string.editor_evidence_reselect : pinned ? R.string.change_evidence : R.string.set_evidence;
        String summary = invalid ? context.getString(R.string.editor_evidence_stale) : state.getString("descendantLabel");
        entry(filters.beginDescendant, R.string.editor_descendant, action, summary, enabled && available, true);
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
