package com.firesahc.xposed.godmodepro.manager.overlay;

import com.firesahc.xposed.godmodepro.ipc.EditorCommand;

/** Only the target confirms the scope and the list that owns the sample element. */
final class EditorRange {
    static final String UNIQUE = "UNIQUE", ELEMENT = "FEED_ELEMENT", ROOT = "FEED_ROOT";

    private EditorRange() {}

    static boolean feed(String mode) {
        return ELEMENT.equals(mode) || ROOT.equals(mode);
    }

    static boolean available(String availability) { return "AVAILABLE".equals(availability); }

    static String command(String selectionId, String current, String next, String availability) {
        if (selectionId == null || selectionId.isEmpty() || next.equals(current)) return null;
        if (!UNIQUE.equals(current) && !feed(current)) return null;
        if (!UNIQUE.equals(next) && (!feed(next) || !available(availability))) return null;
        return EditorCommand.selected("scope:set", selectionId, current, next);
    }
}
