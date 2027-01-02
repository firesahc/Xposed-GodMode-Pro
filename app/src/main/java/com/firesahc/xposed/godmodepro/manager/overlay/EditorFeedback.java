package com.firesahc.xposed.godmodepro.manager.overlay;

import android.os.Bundle;
import android.content.Context;
import com.firesahc.xposed.godmodepro.R;
import com.firesahc.xposed.godmodepro.ipc.CommitReceipt;
import com.firesahc.xposed.godmodepro.ipc.CommitReceipt.Status;

/** The toolbar reports matching results. Only the target decides whether an action is valid. */
final class EditorFeedback {
    private EditorFeedback() {}

    /** A receipt routed to Toast must not reappear when the user reopens a hidden panel. */
    static Bundle withoutReceipt(Bundle state) {
        if (!hasReceipt(state.getString(CommitReceipt.STATUS))) return state;
        Bundle clean = new Bundle(state);
        clean.remove(CommitReceipt.STATUS);
        String notice = clean.getString("receiptNotice", "");
        clean.remove("receiptNotice");
        clean.putString("message", notice);
        if (notice.isEmpty()) clean.remove("messageKind");
        return clean;
    }

    static String summary(Context context, Bundle state) {
        String message = state.getString("message", "");
        if (!message.isEmpty() && !previewSummary(state)) return message;
        if (!state.containsKey("candidateCount")) return "";
        return result(state).summary(context, state.getString("operation"));
    }

    static boolean warning(Bundle state) {
        String message = state.getString("message", "");
        if (!message.isEmpty() && !previewSummary(state))
            return isWarningMessage(state.getString(CommitReceipt.STATUS), state.getString("messageKind"));
        if (state.getBoolean("whole")) return !state.getBoolean("canSave");
        return state.getBoolean("editable") && (!state.getBoolean("located")
                || state.getInt("ambiguousGroups") > 0 || state.getInt("incompleteGroups") > 0);
    }

    private static boolean previewSummary(Bundle state) {
        return !state.containsKey(CommitReceipt.STATUS) && "PREVIEW".equals(state.getString("messageKind"))
                && state.containsKey("candidateCount") && state.getBoolean("previewing");
    }

    static boolean hasReceipt(String status) {
        return Status.CONFIRMED.name().equals(status) || Status.REJECTED.name().equals(status)
                || Status.UNKNOWN.name().equals(status);
    }

    static boolean isWarningMessage(String status, String kind) {
        if (status != null && !Status.CONFIRMED.name().equals(status)) return true;
        return !"INFO".equals(kind) && !"PREVIEW".equals(kind);
    }

    private static Result result(Bundle state) {
        return new Result(state.getInt("candidateCount"), state.getInt("targetCount"), state.getInt("ambiguousGroups"),
                state.getInt("incompleteGroups"), state.getBoolean("located"), state.getBoolean("previewing"),
                state.getString("selectionMode"), state.getBoolean("needsPreview"));
    }

    record Result(int candidates, int targets, int ambiguous, int incomplete, boolean valid, boolean preview,
                  String mode, boolean needsPreview) {
        int template(String operation) {
            if (!valid) {
                if (incomplete > 0) return R.string.match_unreadable;
                if (EditorRange.feed(mode)) return R.string.match_anchor_missing;
                return candidates > 1 ? R.string.match_many : R.string.match_missing;
            }
            if (preview) return operation != null && operation.startsWith("op:modify:")
                    ? R.string.match_modified : R.string.match_hidden;
            if (operation == null || operation.isEmpty()) return R.string.match_choose;
            return needsPreview ? R.string.match_preview : R.string.match_one;
        }

        int unit() {
            return EditorRange.ROOT.equals(mode) ? R.string.match_cards
                    : EditorRange.feed(mode) ? R.string.match_elements : R.string.match_targets;
        }

        String summary(Context context, String operation) {
            int format = template(operation);
            if (!valid) return context.getString(format, incomplete > 0 ? incomplete : candidates);
            String count = context.getString(unit(), targets);
            if (ambiguous > 0) count = context.getString(R.string.match_skipped, count, ambiguous);
            if (incomplete > 0) count = context.getString(R.string.match_incomplete, count, incomplete);
            return context.getString(format, count);
        }
    }
}
