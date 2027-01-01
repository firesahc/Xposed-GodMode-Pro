package com.firesahc.xposed.godmodepro.ipc;

import android.os.Bundle;

/** V9 page identity. Optional observation fields such as windowReady are not defaulted here. */
public final class EditorPage {
    private EditorPage() {}

    public static void requireValid(Bundle page) {
        if (page == null || !page.containsKey("windowId") || !page.containsKey("version")
                || !page.containsKey("position"))
            throw new IllegalArgumentException("Missing editor cursor");
        validate(page.getString("page"), page.getBoolean("editable"), page.getString("selectionId"),
                page.getString("selectionMode"), page.getString("evidenceRole"),
                page.getLong("version", -1), page.getInt("position", -2));
    }

    static void validate(String page, boolean editable, String selection, String mode,
                         String role, long version, int position) {
        if (version < 0 || position < -1 || page == null) throw new IllegalArgumentException("Invalid page");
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
                if (selection == null && mode == null && (!editable || position >= 0)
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
