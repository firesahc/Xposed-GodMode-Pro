package com.firesahc.xposed.godmodepro.manager.control;

import android.content.Context;
import android.os.Bundle;
import com.firesahc.xposed.godmodepro.R;
import com.firesahc.xposed.godmodepro.ipc.EditorNotice;

/** Localize only after reply identity and capabilities have been checked. */
final class EditorMessages {
    private EditorMessages() {}

    static void present(Context context, Bundle page) {
        EditorNotice reason = EditorNotice.decode(page.getString("notice"));
        int id = switch (reason) {
            case NONE -> 0;
            case ELEMENT_LOST -> R.string.notice_element_lost;
            case INVALID_COMMAND -> R.string.notice_invalid_command;
            case WINDOW_CHANGED -> R.string.notice_window_changed;
            case BINDING_CHANGED -> R.string.notice_binding_changed;
            case NO_WINDOW -> R.string.notice_no_window;
            case WINDOW_LOST -> R.string.notice_window_lost;
            case PREVIEW_CANCELLED -> R.string.notice_preview_cancelled;
            case RESELECT_PREVIEW -> R.string.notice_reselect_preview;
            case OFFSCREEN -> R.string.notice_offscreen;
            case CARD_CHANGED -> R.string.notice_card_changed;
            case EVIDENCE_CHANGED -> R.string.notice_evidence_changed;
            case FINISH_BROWSING -> R.string.notice_finish_browsing;
            case SELECT_EVIDENCE -> R.string.notice_select_evidence;
            case SELECTION_CHANGED -> R.string.notice_selection_changed;
            case WINDOW_EVIDENCE_CHANGED -> R.string.notice_window_evidence_changed;
            case SELECT_IDLE -> R.string.notice_select_idle;
            case FINISH_EVIDENCE -> R.string.notice_finish_evidence;
            case WINDOW_PAGE_REQUIRED -> R.string.notice_window_page_required;
            case WINDOW_SCOPE_CHANGED -> R.string.notice_window_scope_changed;
            case DISMISS_UNAVAILABLE -> R.string.notice_dismiss_unavailable;
            case BROWSE_REQUIRED -> R.string.notice_browse_required;
            case RESELECT_SCOPE -> R.string.notice_reselect_scope;
            case INVALID_OPERATION -> R.string.notice_invalid_operation;
            case INVALID_SCOPE -> R.string.notice_invalid_scope;
            case CARD_ANCHOR_REQUIRED -> R.string.notice_card_anchor_required;
            case SCOPE_RESET -> R.string.notice_scope_reset;
            case SELECT_ELEMENT -> R.string.notice_select_element;
            case RANGE_EXPIRED -> R.string.notice_range_expired;
            case OPERATION_REQUIRED -> R.string.notice_operation_required;
            case ADJUST_CONDITIONS -> R.string.notice_adjust_conditions;
            case PREVIEW_FAILED -> R.string.notice_preview_failed;
            case SEQUENCE_CHANGED -> R.string.notice_sequence_changed;
            case NO_DESCENDANTS -> R.string.notice_no_descendants;
            case NO_ELEMENTS -> R.string.notice_no_elements;
            case INVALID_EVIDENCE -> R.string.notice_invalid_evidence;
            case DISTINCT_FEATURES_REQUIRED -> R.string.notice_distinct_features_required;
            case DESCENDANT_CHANGED -> R.string.notice_descendant_changed;
            case DISMISS_CONFIRM -> R.string.notice_dismiss_confirm;
            case DISMISS_EVIDENCE_REQUIRED -> R.string.notice_dismiss_evidence_required;
            case INVALID_CONDITION -> R.string.notice_invalid_condition;
            case CONDITIONS_CHANGED -> R.string.notice_conditions_changed;
            case UNKNOWN -> R.string.notice_unknown;
            case MODIFIED_CARDS -> R.string.notice_modified_cards;
            case MODIFIED_ELEMENTS -> R.string.notice_modified_elements;
            case HIDDEN_CARDS -> R.string.notice_hidden_cards;
            case HIDDEN_ELEMENTS -> R.string.notice_hidden_elements;
        };
        int count = page.getInt("targetCount");
        String kind = switch (reason) {
            case PREVIEW_CANCELLED, DISMISS_CONFIRM, NONE, UNKNOWN -> "INFO";
            case MODIFIED_CARDS, MODIFIED_ELEMENTS, HIDDEN_CARDS, HIDDEN_ELEMENTS -> "PREVIEW";
            default -> "WARNING";
        };
        String message = id == 0 ? "" : context.getString(id, count);
        if (page.getBoolean("observationIncomplete")) {
            String warning = context.getString(R.string.notice_incomplete);
            message = message.isEmpty() ? warning : context.getString(R.string.notice_pair, warning, message);
            kind = "WARNING";
        }
        page.putString("message", message);
        page.putString("messageKind", kind);
        for (String key : new String[]{"evidence", "evidenceDescendant", "evidence2", "evidence2Descendant", "descendant"}) {
            String name = page.getString(key + "Class");
            if (name == null) continue;
            String resource = page.getString(key + "Resource");
            if (resource != null) name = context.getString(R.string.notice_pair, name, resource);
            String text = page.getString(key + "Text");
            if (text != null) name = context.getString(R.string.notice_text, name, text);
            String description = page.getString(key + "Description");
            if (description != null) name = context.getString(R.string.notice_description, name, description);
            page.putString(key + "Label", name);
        }
        if (page.getBoolean("whole")) page.putString("element", context.getString(R.string.notice_whole));
        String container = page.getString("containerClass");
        if (container != null) {
            String list = context.getString(R.string.notice_list, container);
            String resource = page.getString("containerResource");
            if (resource != null) list = context.getString(R.string.notice_pair, list, resource);
            String path = page.getString("containerPath");
            if (path != null) list = context.getString(R.string.notice_path, list, path);
            page.putString("ruleList", context.getString(R.string.notice_item, list,
                    page.getString("itemRootClass"), page.getInt("viewType")));
        }
    }
}
