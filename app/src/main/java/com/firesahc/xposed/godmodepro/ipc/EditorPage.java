package com.firesahc.xposed.godmodepro.ipc;

import android.os.Bundle;
import com.firesahc.xposed.godmodepro.rule.Rule;

/** Editor page identity. Optional observation fields such as windowReady are not defaulted here. */
public final class EditorPage {
    private EditorPage() {}

    @SuppressWarnings("deprecation")
    public static void requireCapture(Bundle reply) {
        // A refused save deliberately sends putString("rule", null).
        if (reply == null || !reply.containsKey("rule")) throw new IllegalArgumentException("Missing capture");
        String rule = reply.getString("rule");
        if (rule == null && reply.get("rule") != null) throw new IllegalArgumentException("Invalid capture");
        boolean recovering = Boolean.TRUE.equals(optional(reply, "recovering", Boolean.class));
        boolean needsOperation = Boolean.TRUE.equals(optional(reply, "needsOperation", Boolean.class));
        if (rule != null && (rule.isBlank() || recovering || needsOperation))
            throw new IllegalArgumentException("Invalid capture result");
    }

    public static void requireValid(Bundle page) {
        if (page == null) throw new IllegalArgumentException("Missing editor page");
        String name = page.getString("page");
        optional(page, "notice", String.class);
        optional(page, "observationIncomplete", Boolean.class);
        Integer slot = optional(page, "evidenceSlot", Integer.class);
        Integer count = optional(page, "evidenceCount", Integer.class);
        boolean dismiss = Boolean.TRUE.equals(optional(page, "canDismiss", Boolean.class));
        int limit = Rule.WindowSelector.MAX_FEATURES;
        for (int i = 0; i < limit; i++) {
            String key = i == 0 ? "evidence" : "evidence2";
            boolean present = Boolean.TRUE.equals(optional(page, key, Boolean.class));
            boolean invalid = Boolean.TRUE.equals(optional(page, key + "Invalid", Boolean.class));
            if ((present || invalid) != (count != null && i < count) || present && invalid
                    || invalid && (page.getBoolean("canSave") || page.getBoolean("windowReady")))
                throw new IllegalArgumentException("Inconsistent window feature");
        }
        if (slot != null && (slot < 0 || slot >= limit) || count != null && (count < 0 || count > limit)
                || dismiss && (count == null || count != limit || !page.getBoolean("canClose")
                || !page.getBoolean("windowReady") || !page.getBoolean("evidence") || !page.getBoolean("evidence2")))
            throw new IllegalArgumentException("Invalid window features");
        long version = page.getLong("version", -1);
        int position = page.getInt("position", -2);
        validateCursor(name, page.getLong("windowId", -1), version, position, page.getInt("total", -1));
        validate(name, Boolean.TRUE.equals(optional(page, "editable", Boolean.class)),
                optional(page, "selectionId", String.class), optional(page, "selectionMode", String.class),
                optional(page, "evidenceRole", String.class), version, position);
        // The picker owner checks ticket correspondence. Do not hide conflicting replies
        // by treating a field of the wrong type as absent.
        optional(page, "pickTicket", String.class);
        optional(page, "restoredPick", String.class);
        optional(page, "reselectTicket", String.class);
        optional(page, "imageCapable", Boolean.class);
        String ticket = optional(page, "recoveryTicket", String.class);
        boolean recovering = Boolean.TRUE.equals(optional(page, "recovering", Boolean.class));
        boolean range = Boolean.TRUE.equals(optional(page, "rangePreviewing", Boolean.class));
        if (ticket != null) EditorCommand.id(ticket);
        if (recovering || range || ticket != null) {
            if (!"FEED_ROOT".equals(page.getString("selectionMode")) || !"op:gone".equals(page.getString("operation"))
                    || recovering == range || range != page.getBoolean("previewing") || ticket != null && !recovering
                    || recovering && (page.getBoolean("canPreview") || page.getBoolean("canSave")))
                throw new IllegalArgumentException("Invalid preview recovery");
        }
    }

    // Typed Bundle getters silently treat a wrong type as an absent optional field.
    @SuppressWarnings("deprecation")
    private static <T> T optional(Bundle page, String key, Class<T> type) {
        if (!page.containsKey(key)) return null;
        Object value = page.get(key);
        if (!type.isInstance(value)) throw new IllegalArgumentException("Invalid editor field " + key);
        return type.cast(value);
    }

    static void validateCursor(String page, long window, long version, int position, int total) {
        if (window < 0 || window == 0 && !"windows".equals(page))
            throw new IllegalArgumentException("Invalid editor window");
        if (total < 0 || (total == 0 ? position != -1 : position < 0 || position >= total))
            throw new IllegalArgumentException("Invalid editor position");
        boolean sequence = "elements".equals(page) || "evidence".equals(page);
        if (sequence ? version <= 0 : version != 0 || total != 0)
            throw new IllegalArgumentException("Inconsistent editor cursor");
    }

    static void validate(String page, boolean editable, String selection, String mode,
                         String role, long version, int position) {
        if (page == null || editable && (version <= 0 || position < 0)) throw new IllegalArgumentException("Invalid page");
        switch (page) {
            case "elements" -> {
                if (role != null) break;
                if (!editable && selection == null && mode == null) return;
                if (editable && selection != null && EditorCommand.modeValid(mode)) {
                    EditorCommand.id(selection);
                    return;
                }
            }
            case "evidence" -> {
                if (selection == null && mode == null
                        && ("WINDOW_ELEMENT".equals(role) || "WINDOW_DESCENDANT".equals(role)
                        || "ELEMENT_DESCENDANT".equals(role))) return;
            }
            case "whole", "windows" -> {
                if (!editable && role == null && selection == null && mode == null) return;
            }
        }
        throw new IllegalArgumentException("Inconsistent editor page");
    }
}
