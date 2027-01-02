package com.firesahc.xposed.godmodepro.runtime.editor;

import android.os.Bundle;
import com.firesahc.xposed.godmodepro.ipc.EditorNotice;

import com.firesahc.xposed.godmodepro.ipc.OperationCommand;
import com.firesahc.xposed.godmodepro.rule.Rule;
import com.firesahc.xposed.godmodepro.runtime.window.EditSession;
import com.firesahc.xposed.godmodepro.runtime.window.ElementSelectionOptions;

/** Writes page fields from observed values. No navigation, live views or session access. */
final class EditorPageReply {
    private EditorPageReply() {}

    static Bundle cursor(String page, long version, int position, int total, boolean browsing,
                         String role, boolean choosingDescendant) {
        Bundle out = new Bundle();
        out.putString("page", role == null ? page : "evidence");
        out.putLong("version", version);
        out.putInt("position", position);
        out.putInt("total", total);
        out.putBoolean("browsing", browsing);
        out.putBoolean("choosingDescendant", choosingDescendant);
        if (role != null) out.putString("evidenceRole", role);
        return out;
    }

    static void window(Bundle out, int index, long id, int count, boolean canClose, String kind,
                       String host) {
        out.putInt("windowIndex", index);
        out.putLong("windowId", id);
        out.putInt("windowCount", count);
        out.putBoolean("canClose", canClose);
        out.putString("windowKind", kind);
        if (host != null) out.putString("host", host);
    }

    static void descendant(Bundle out, boolean canChoose, boolean selected, boolean invalid,
                           Rule.ElementSelector marker) {
        out.putBoolean("canChooseDescendant", canChoose);
        out.putBoolean("descendant", selected);
        out.putBoolean("descendantInvalid", invalid);
        if (marker != null) putEvidence(out, "descendant", marker);
    }

    static void scope(Bundle out, EditSession.WindowInfo info, Rule.WindowSelector selector,
                      java.util.List<Rule.ElementConditions> features, boolean firstInvalid, boolean secondInvalid) {
        out.putInt("evidenceCount", features.size());
        for (int i = 0; i < features.size(); i++) {
            String key = i == 0 ? "evidence" : "evidence2";
            boolean invalid = i == 0 ? firstInvalid : secondInvalid;
            out.putBoolean(key + "Invalid", invalid);
            out.putBoolean(key, !invalid);
            if (invalid) continue;
            var feature = features.get(i);
            putEvidence(out, key, feature.self());
            if (feature.descendant() != null) putEvidence(out, key + "Descendant", feature.descendant());
        }
        if (info != null) {
            selector = info.selector();
            out.putBoolean("windowReady", selector != null && !firstInvalid && !secondInvalid);
        }
        if (selector != null) out.putString("owner", selector.owner());
    }

    static void element(Bundle out, ElementInfo observed, boolean whole, Rule.ElementTargetSelector rule,
                        ElementSelectionOptions candidate, Rule.ElementSelector condition) {
        // A rule may ignore a field or match just a substring. Always show the actual cursor node.
        out.putBoolean("canConfirmEvidence", condition != null);
        out.putString("elementClass", observed.viewClass());
        out.putString("elementResource", observed.resource());
        out.putString("elementText", observed.text());
        out.putString("elementDescription", observed.description());
        out.putString("element", whole ? "" : observed.summary());
        if (candidate != null) {
            options(out, observed, candidate, condition != null);
            if (condition == null) {
                out.putString("ruleClass", observed.viewClass());
                out.putString("ruleResource", observed.resource());
            }
        }
        var filters = rule != null ? rule.conditions().self() : condition;
        if (filters != null) {
            out.putString("ruleClass", filters.viewClass());
            out.putString("ruleResource", filters.resource());
            out.putString("ruleParent", filters.parentClass());
            if (filters.path() != null) out.putString("rulePath", filters.path().toString());
        }
        if (rule != null && rule.item() != null && rule.item().container().path() != null)
            out.putString("containerPath", rule.item().container().path().toString());
    }

    private static void options(Bundle out, ElementInfo observed, ElementSelectionOptions options, boolean located) {
        out.putBoolean("editable", true);
        out.putBoolean("located", located);
        out.putBoolean("parent", options.parent());
        out.putBoolean("path", options.path());
        putCondition(out, "text", observed.text(), options.text());
        putCondition(out, "description", observed.description(), options.description());
    }

    static void selection(Bundle out, ElementInfo observed, EditSession.Selection selection,
                          ElementSelectionOptions options, boolean located, String id, Rule.ElementOperation operation) {
        options(out, observed, options, located);
        out.putString("selectionId", id);
        if (operation != null) out.putString("operation", OperationCommand.encode(operation));
        out.putString("selectionMode", options.mode().name());
        out.putString("feedAvailability", selection.availability().name());
        var item = selection.item();
        if (item != null) {
            out.putString("containerClass", item.container().viewClass());
            out.putString("containerResource", item.container().resource());
            out.putString("itemRootClass", item.rootClass());
            out.putInt("viewType", item.viewType());
        }
        out.putInt("attachedItemCount", selection.attached());
        out.putInt("eligibleItemCount", selection.eligible());
        out.putInt("incompleteGroups", selection.incomplete());
        out.putInt("candidateCount", selection.count());
        out.putInt("targetCount", selection.targetCount());
        out.putInt("ambiguousGroups", selection.ambiguousGroups());
    }

    static void actions(Bundle out, EditorNotice message, boolean complete, boolean whole, boolean editing,
                        EditSession.Selection selection, boolean previewing, boolean needsPreview, Rule draft) {
        out.putString("notice", message.name());
        out.putBoolean("observationIncomplete", !complete);
        out.putBoolean("whole", whole);
        out.putBoolean("previewing", previewing);
        out.putBoolean("needsPreview", editing && needsPreview);
        out.putBoolean("canPreview", editing && draft != null && selection != null);
        out.putBoolean("canSave", (whole || editing) && draft != null && (!needsPreview || previewing));
    }

    static void recovery(Bundle out, boolean recovering, String ticket, boolean rangePreviewing) {
        if (recovering) {
            out.putBoolean("recovering", true);
            if (ticket != null) out.putString("recoveryTicket", ticket);
            out.putBoolean("canPreview", false);
            out.putBoolean("canSave", false);
        }
        if (rangePreviewing) out.putBoolean("rangePreviewing", true);
    }

    static void originals(Bundle out, int width, int height, float alpha, boolean imageCapable) {
        out.putInt("originalWidth", width);
        out.putInt("originalHeight", height);
        if (Float.isFinite(alpha)) out.putFloat("originalAlpha", alpha);
        out.putBoolean("imageCapable", imageCapable);
    }

    static void originalText(Bundle out, float size, String text) {
        out.putBoolean("textCapable", true);
        if (Float.isFinite(size)) out.putFloat("originalTextSize", size);
        if (text != null) out.putString("originalText", text);
    }

    private static void putEvidence(Bundle out, String prefix, Rule.ElementSelector marker) {
        if (marker.viewClass() != null) out.putString(prefix + "Class", marker.viewClass());
        if (marker.resource() != null) out.putString(prefix + "Resource", marker.resource());
        if (marker.text() != null) putCondition(out, prefix + "Text", marker.text().value(), marker.text());
        if (marker.description() != null)
            putCondition(out, prefix + "Description", marker.description().value(), marker.description());
        out.putString(prefix + "Parent", marker.parentClass());
        if (marker.path() != null) out.putString(prefix + "Path", marker.path().toString());
    }

    private static void putCondition(Bundle out, String key, String observed, Rule.TextCondition condition) {
        out.putString(key, observed);
        if (condition != null) {
            out.putString(key + "Mode", condition.mode().name());
            out.putString(key + "Value", condition.value());
        }
    }
}
