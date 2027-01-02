package com.firesahc.xposed.godmodepro.manager.overlay;

/** Local panels belong to one remote page and never change the target's selection. */
final class EditorPages {
    enum Panel { MAIN, CONDITIONS, RANGE, DETAILS, WINDOW_DETAILS }
    enum Recognition {
        HIDDEN, EDIT, SUMMARY, DETAILS;

        boolean canEnter(boolean windowReady, boolean evidenceInvalid) {
            return this == EDIT && windowReady && !evidenceInvalid;
        }
    }
    private Panel panel = Panel.MAIN;
    private int conditionsScroll, windowScroll, descendantOrigin;

    Panel panel() { return panel; }
    void open(Panel next) {
        panel = next;
        conditionsScroll = 0;
    }

    int navigate(Panel next, int scroll) {
        int restore = panel == Panel.WINDOW_DETAILS && next == Panel.MAIN ? windowScroll : 0;
        windowScroll = next == Panel.WINDOW_DETAILS ? scroll : 0;
        open(next);
        return restore;
    }

    Recognition windowMode(String page, boolean hasWindow) {
        Recognition mode = recognition(page, hasWindow);
        return panel == Panel.WINDOW_DETAILS && mode != Recognition.HIDDEN ? Recognition.DETAILS : mode;
    }

    void rememberScroll(int y) { conditionsScroll = y; }
    int scroll() { return panel == Panel.CONDITIONS ? conditionsScroll : 0; }

    // The picker can open its own condition input without losing the target's scroll position.
    void rememberDescendantOrigin(int y) { descendantOrigin = y; }
    static boolean parentOf(String page, String role, String childRole) {
        return "elements".equals(page) && "ELEMENT_DESCENDANT".equals(childRole)
                || "evidence".equals(page) && "WINDOW_ELEMENT".equals(role)
                && "WINDOW_DESCENDANT".equals(childRole);
    }

    int remotePage(boolean returnToFilters) {
        open(returnToFilters ? Panel.CONDITIONS : Panel.MAIN);
        if (returnToFilters) conditionsScroll = descendantOrigin;
        return scroll();
    }

    static boolean feedbackVisible(String page, Panel panel, boolean warning) {
        if (panel == Panel.WINDOW_DETAILS) return false;
        if (panel == Panel.DETAILS) return "elements".equals(page) && warning;
        return panel != Panel.MAIN || !"evidence".equals(page);
    }

    static Recognition recognition(String page, boolean hasWindow) {
        if (!hasWindow) return Recognition.HIDDEN;
        if ("windows".equals(page)) return Recognition.EDIT;
        if ("whole".equals(page)) return Recognition.SUMMARY;
        return Recognition.HIDDEN;
    }
}
