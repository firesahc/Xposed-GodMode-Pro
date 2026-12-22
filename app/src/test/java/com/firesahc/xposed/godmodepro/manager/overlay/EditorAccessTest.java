package com.firesahc.xposed.godmodepro.manager.overlay;

import org.junit.Test;

import static org.junit.Assert.*;

public class EditorAccessTest {
    private final EditorAccess disabled = new EditorAccess(false, true, 0);
    private final EditorAccess allowed = disabled.withEnabled(true);

    @Test public void disabledBlocksBothEntrancesEvenWhenShortcutWasRequested() {
        assertFalse(disabled.accepts(EditorAccess.TILE, 0));
        assertFalse(disabled.accepts(EditorAccess.NOTIFICATION, 0));
        assertFalse(disabled.showShortcut(false, true));
    }

    @Test public void tileDoesNotRequireNotificationPreference() {
        EditorAccess tileOnly = new EditorAccess(true, false, 1);
        assertTrue(tileOnly.accepts(EditorAccess.TILE, 1));
        assertFalse(tileOnly.accepts(EditorAccess.NOTIFICATION, 1));
        assertFalse(tileOnly.showShortcut(false, true));
    }

    @Test public void shortcutOnlyAppearsWhenAllowedAndIdle() {
        assertTrue(allowed.accepts(EditorAccess.NOTIFICATION, 1));
        assertTrue(allowed.showShortcut(false, true));
        assertFalse(allowed.showShortcut(true, true));
        assertFalse(allowed.showShortcut(false, false));
    }

    @Test public void disablingInvalidatesWorkButPreservesPreference() {
        EditorAccess off = allowed.withEnabled(false);
        assertFalse(off.current(allowed.generation()));
        assertTrue(off.shortcut());
        assertFalse(off.showShortcut(false, true));
        EditorAccess reopened = off.withEnabled(true);
        assertTrue(reopened.showShortcut(false, true));
        assertFalse(reopened.accepts(EditorAccess.TILE, allowed.generation()));
        assertFalse(reopened.accepts(EditorAccess.NOTIFICATION, allowed.generation()));
        assertTrue(reopened.accepts(EditorAccess.TILE, reopened.generation()));
    }

    @Test public void unknownAndLegacyIntentsCannotStartEditing() {
        assertFalse(allowed.accepts(null, -1));
        assertFalse(allowed.accepts("unknown", allowed.generation()));
        assertSame(allowed, allowed.withEnabled(true));
    }
}
