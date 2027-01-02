package com.firesahc.xposed.godmodepro.runtime.editor;

import android.os.Bundle;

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
                       Rule.ElementConditions marker, String host) {
        out.putInt("windowIndex", index);
        out.putLong("windowId", id);
        out.putInt("windowCount", count);
        out.putBoolean("canClose", canClose);
        out.putString("windowKind", kind);
        out.putString("evidenceLabel", marker == null ? "" : describe(marker.self()));
        if (host != null) out.putString("host", host);
    }

    static void descendant(Bundle out, boolean canChoose, boolean selected, boolean invalid,
                           Rule.ElementSelector marker) {
        out.putBoolean("canChooseDescendant", canChoose);
        out.putBoolean("descendant", selected);
        out.putBoolean("descendantInvalid", invalid);
        if (marker != null) out.putString("descendantLabel", describe(marker));
    }

    static void scope(Bundle out, EditSession.WindowInfo info, Rule.WindowSelector selector,
                      Rule.ElementConditions evidence, boolean invalid) {
        out.putBoolean("evidence", evidence != null);
        if (info != null) {
            selector = info.selector();
            out.putString("titleState", info.titleState().name());
            out.putString("owner", info.owner());
            if (evidence != null) {
                putEvidence(out, "evidence", evidence.self());
                if (evidence.descendant() != null) {
                    putEvidence(out, "evidenceDescendant", evidence.descendant());
                    out.putString("evidenceDescendantLabel", describe(evidence.descendant()));
                }
            }
            out.putBoolean("windowReady", selector != null);
            out.putBoolean("evidenceInvalid", invalid);
            out.putString("windowTitle", selector == null || selector.title() == null ? "" : selector.title().value());
        } else if (selector != null) {
            out.putString("owner", selector.owner());
        }
        if (selector != null && selector.title() != null) out.putString("matchedTitle", selector.title().value());
    }

    static void element(Bundle out, ElementInfo observed, boolean whole, Rule.ElementTargetSelector rule,
                        ElementSelectionOptions candidate, Rule.ElementSelector condition) {
        // A rule may ignore a field or match just a substring. Always show the actual cursor node.
        out.putBoolean("canConfirmEvidence", condition != null);
        out.putString("elementClass", observed.viewClass());
        out.putString("elementResource", observed.resource());
        out.putString("elementText", observed.text());
        out.putString("elementDescription", observed.description());
        out.putString("element", whole ? "整个弹窗" : observed.summary());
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
        if (rule != null && rule.item() != null) out.putString("ruleList", listConditions(rule.item()));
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
        out.putString("feedAvailability", selection.availability());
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

    static void actions(Bundle out, String message, boolean complete, boolean whole, boolean editing,
                        EditSession.Selection selection, boolean previewing, boolean needsPreview, Rule draft) {
        out.putString("message", complete ? message : "窗口结构过大或正在变化，无法完整读取元素");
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

    private static String listConditions(Rule.ItemScope item) {
        Rule.ElementSelector container = item.container();
        String details = "列表 · " + container.viewClass();
        if (container.resource() != null) details += " · " + container.resource();
        if (container.path() != null) details += " · 路径 " + container.path();
        if (item.rootClass() != null) details += "\n项根 · " + item.rootClass();
        if (item.viewType() != null) details += " · 类型 " + item.viewType();
        return details;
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

    private static String describe(Rule.ElementSelector marker) {
        String result = marker.viewClass();
        if (marker.resource() != null) result += " · " + marker.resource();
        if (marker.text() != null) result += " · 文字「" + marker.text().value() + "」";
        if (marker.description() != null) result += " · 描述「" + marker.description().value() + "」";
        return result;
    }

    private static void putCondition(Bundle out, String key, String observed, Rule.TextCondition condition) {
        out.putString(key, observed);
        if (condition != null) {
            out.putString(key + "Mode", condition.mode().name());
            out.putString(key + "Value", condition.value());
        }
    }
}
