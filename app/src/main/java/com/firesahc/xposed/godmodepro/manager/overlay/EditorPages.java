package com.firesahc.xposed.godmodepro.manager.overlay;

/** Local panels belong to one remote page and never change the target's selection. */
final class EditorPages {
    enum Panel { MAIN, CONDITIONS, RANGE, DETAILS }
    enum Recognition {
        HIDDEN, EDIT, SUMMARY;

        boolean canEnter(boolean windowReady, boolean evidenceInvalid) {
            return this == EDIT && windowReady && !evidenceInvalid;
        }
    }
    private Panel panel = Panel.MAIN;
    private int conditionsScroll;

    Panel panel() { return panel; }
    void open(Panel next) {
        panel = next;
        conditionsScroll = 0;
    }

    void rememberScroll(int y) { conditionsScroll = y; }
    int scroll() { return panel == Panel.CONDITIONS ? conditionsScroll : 0; }

    static Recognition recognition(String page, boolean hasWindow) {
        if (!hasWindow) return Recognition.HIDDEN;
        if ("windows".equals(page)) return Recognition.EDIT;
        if ("whole".equals(page)) return Recognition.SUMMARY;
        return Recognition.HIDDEN;
    }
}
