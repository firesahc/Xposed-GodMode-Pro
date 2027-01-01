package com.firesahc.xposed.godmodepro.manager.overlay;

import android.os.Bundle;
import com.firesahc.xposed.godmodepro.ipc.CommitReceipt;
import com.firesahc.xposed.godmodepro.ipc.CommitReceipt.Status;

/** The toolbar reports matching results. Only the target decides whether an action is valid. */
final class EditorFeedback {
    private EditorFeedback() {}

    static String summary(Bundle state) {
        String message = state.getString("message", "");
        if (!message.isEmpty() && !previewSummary(state)) return message;
        if (!state.containsKey("candidateCount")) return "";
        return result(state).summary(state.getString("operation"));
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
        String summary(String operation) {
            boolean feed = EditorRange.feed(mode);
            if (!valid) {
                if (incomplete > 0) return "有 " + incomplete + " 张卡片读取不完整 · 请重新选择";
                if (feed) return "未定位基准元素 · 请调整条件";
                if (candidates > 1) return "候选 " + candidates + " 个 · 请限定条件";
                return "无法定位 · 请调整条件";
            }
            String count = targets + (EditorRange.ROOT.equals(mode) ? " 张卡片" : feed ? " 个元素" : " 个");
            if (ambiguous > 0) count += " · 跳过 " + ambiguous + " 张歧义卡片";
            if (incomplete > 0) count += " · " + incomplete + " 张读取不完整";
            if (preview) {
                boolean modifying = operation != null && operation.startsWith("op:modify:");
                return (modifying ? "预览中 · 已修改 " : "预览中 · 已隐藏 ") + count;
            }
            if (operation == null || operation.isEmpty()) return "命中 " + count + " · 请选择移除或修改";
            if (needsPreview) return "命中 " + count + " · 请先预览";
            return "唯一匹配 · 命中 " + count;
        }
    }
}
