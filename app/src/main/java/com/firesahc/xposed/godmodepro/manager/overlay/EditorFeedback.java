package com.firesahc.xposed.godmodepro.manager.overlay;

import android.os.Bundle;

/** The toolbar reports matching results. Only the target decides whether an action is valid. */
final class EditorFeedback {
    private EditorFeedback() {}

    static String summary(Bundle state) {
        String message = state.getString("message", "");
        if (!message.isEmpty()) return message;
        if (!state.containsKey("candidateCount")) return state.getString("scope", "");
        return result(state).summary(state.getString("operation"));
    }

    static boolean warning(Bundle state) {
        String message = state.getString("message", "");
        if (!message.isEmpty()) return isWarningMessage(message);
        if (state.getBoolean("whole")) return !state.getBoolean("canSave");
        return state.getBoolean("editable") && (!state.getBoolean("located")
                || state.getInt("ambiguousGroups") > 0);
    }

    // Existing target and storage replies contain free-form messages without a severity field.
    static boolean isWarningMessage(String message) {
        return !message.startsWith("预览中") && !"已取消预览".equals(message)
                && !"规则已保存".equals(message) && !"已撤销".equals(message)
                && !"确认后将关闭匹配的弹窗".equals(message);
    }

    private static Result result(Bundle state) {
        return new Result(state.getInt("candidateCount"), state.getInt("targetCount"), state.getInt("ambiguousGroups"),
                state.getBoolean("located"), state.getBoolean("previewing"), state.getBoolean("all"),
                state.getBoolean("item"), state.getBoolean("itemRoot"));
    }

    record Result(int candidates, int targets, int skipped, boolean valid, boolean preview, boolean all,
                  boolean item, boolean itemRoot) {
        String summary(String operation) {
            if (!valid) {
                if (item) return "未定位所选项 · 请调整条件";
                if (candidates > 1 && !all) return "候选 " + candidates + " 个 · 请限定条件";
                return "无法定位 · 请调整条件";
            }
            String count = targets + (itemRoot ? " 项" : " 个");
            boolean modifying = operation != null && operation.startsWith("op:modify:");
            if (preview) return (modifying ? "预览中 · 已修改 " : "预览中 · 已隐藏 ") + count;
            if (operation == null || operation.isEmpty()) {
                String skippedHint = skipped > 0 ? " · 跳过 " + skipped + " 项" : "";
                return "命中 " + count + skippedHint + " · 请选择移除或修改";
            }
            if (skipped > 0) return "命中 " + count + " · 跳过 " + skipped + " 项 · 请先预览";
            if (all || item) return (item ? "逐项" : "全部") + "命中 " + count + " · 请先预览";
            if (modifying) return "命中 " + count + " · 请先预览";
            return "唯一匹配 · 命中 " + count;
        }
    }
}
