package com.firesahc.xposed.godmodepro.manager.overlay;

/** Local pages never change the remote selection. Evidence temporarily owns the cursor. */
final class EditorPages {
    enum Panel { MAIN, CONDITIONS, RANGE, DETAILS }
    private Panel panel = Panel.MAIN;
    private int conditionsScroll;

    Panel panel() { return panel; }
    void open(Panel next) {
        panel = next;
        conditionsScroll = 0;
    }

    void rememberScroll(int y) { conditionsScroll = y; }
    int scroll() { return panel == Panel.CONDITIONS ? conditionsScroll : 0; }

    void transition(String from, String to, boolean changedTarget, int scroll) {
        if (!changedTarget) {
            if (to.equals(from)) return;
            if (panel == Panel.CONDITIONS) {
                if ("elements".equals(from) && "evidence".equals(to)) {
                    rememberScroll(scroll);
                    return;
                }
                if ("evidence".equals(from) && "elements".equals(to)) return;
            }
        }
        open(Panel.MAIN);
    }
}
