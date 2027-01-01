package com.firesahc.xposed.godmodepro.manager.overlay;

import org.junit.Test;

import static org.junit.Assert.*;

public class EditorFlightTest {
    private final EditorCommands commands = new EditorCommands();
    private final EditorAccess allowed = new EditorAccess(true, false, 7);

    @Test public void switchInvalidatesTheWriteButKeepsTheWorkerSlotUntilReturn() {
        var save = commands.begin("save", "original", true, 7, 10);
        assertTrue(commands.current(save, allowed));
        commands.invalidate();
        commands.offer("select");
        assertFalse(commands.current(save, allowed));
        assertTrue(commands.busy());
        commands.received(save.session(), "late");
        assertNull(commands.takeReceipt());
        assertTrue(commands.retire(save));
        var select = commands.begin(commands.poll(), "other", true, 7, 25);
        assertEquals("select", select.action());
        assertFalse(commands.retire(save));
        assertTrue(commands.current(select, allowed));
        assertTrue(commands.retire(select));
        assertFalse(commands.busy());
    }

    @Test public void duplicateCallbackCannotReleaseAnIdenticalPoll() {
        var first = commands.begin("follow", null, false, 7, 1);
        assertTrue(commands.retire(first));
        var second = commands.begin("follow", null, false, 7, 1);
        assertEquals(first, second);
        assertFalse(commands.retire(first));
        assertTrue(commands.current(second, allowed));
    }

    @Test public void permissionReopenedDuringCaptureCannotAuthorizeTheOriginalWrite() {
        var save = commands.begin("save", "target", false, 7, 40);
        EditorAccess disabled = allowed.withEnabled(false);
        assertFalse(commands.current(save, disabled));
        assertFalse(commands.current(save, disabled.withEnabled(true)));
    }

    @Test public void watchdogUsesDispatchTimeAndCannotEraseAConfirmedReceipt() {
        assertFalse(commands.stalled(10_000));
        var work = commands.begin("save", "target", false, 7, 0);
        commands.received(work.session(), "confirmed");
        assertFalse(commands.stalled(6_000));
        assertTrue(commands.stalled(6_001));
        assertEquals("confirmed", commands.invalidate());
        assertFalse(commands.current(work, allowed));
        commands.received(work.session(), "late");
        assertNull(commands.takeReceipt());
        assertTrue(commands.retire(work));
        assertFalse(commands.stalled(6_002));
    }

    @Test public void pickerRecoveryUsesTheOriginalModeAndTarget() {
        var manual = commands.begin("resumePick:t", "left", true, 7, 100);
        assertTrue(manual.canResumePick("right", true));
        assertFalse(manual.canResumePick("left", false));
        assertTrue(commands.retire(manual));
        var automatic = commands.begin("resumePick:u", "left", false, 7, 200);
        assertFalse(automatic.canResumePick("right", true));
        assertFalse(automatic.canResumePick(null, true));
        assertTrue(automatic.canResumePick("left", false));
    }
}
