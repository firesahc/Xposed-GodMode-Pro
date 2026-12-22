package com.firesahc.xposed.godmodepro.manager.overlay;

/** A generation changes whenever the user changes editing permission. */
record EditorAccess(boolean enabled, boolean shortcut, long generation) {
    static final String TILE = "tile";
    static final String NOTIFICATION = "notification";

    EditorAccess withEnabled(boolean allow) {
        return allow == enabled ? this : new EditorAccess(allow, shortcut, generation + 1);
    }

    boolean showShortcut(boolean running, boolean notificationsAllowed) {
        return enabled && shortcut && !running && notificationsAllowed;
    }

    boolean current(long requestedGeneration) {
        return enabled && requestedGeneration == generation;
    }

    boolean accepts(String source, long requestedGeneration) {
        return current(requestedGeneration) &&
                (TILE.equals(source) || (NOTIFICATION.equals(source) && shortcut));
    }
}
