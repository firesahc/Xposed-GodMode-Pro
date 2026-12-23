package com.firesahc.xposed.godmodepro.manager.overlay;

import org.junit.Test;

import static org.junit.Assert.*;

public class EditorCommandsTest {
    private final EditorCommands commands = new EditorCommands();

    @Test public void manualChoiceAndActiveGesturesKeepTheirGrant() {
        assertEquals("targets", EditorCommands.heartbeat(true, false, false, false, false));
        assertEquals("status", EditorCommands.heartbeat(false, true, true, false, false));
        assertEquals("status", EditorCommands.heartbeat(false, false, true, true, false));
        assertEquals("status", EditorCommands.heartbeat(false, false, true, false, true));
        assertEquals("follow", EditorCommands.heartbeat(false, false, true, false, false));
        assertEquals("follow", EditorCommands.heartbeat(false, true, false, false, false));
    }

    @Test public void rapidDragKeepsOnlyLastPosition() {
        for (int i = 0; i < 2000; i++) commands.offer("seek:1:" + i);
        assertFalse(commands.hasBarrier());
        assertEquals("seek:1:1999", commands.poll());
        assertNull(commands.poll());
    }

    @Test public void releaseSupersedesPendingSeekAndSurvivesNextGesture() {
        commands.offer("seek:2:15");
        commands.offer("finish:2:17");
        commands.offer("seek:3:20");
        commands.offer("finish:3:30");
        assertTrue(commands.hasBarrier());
        assertEquals("finish:2:17", commands.poll());
        assertEquals("finish:3:30", commands.poll());
        assertNull(commands.poll());
    }

    @Test public void stepsAndSideEffectsAreOrderedBarriers() {
        String[] actions = {"seek:1:4", "next", "next", "prev", "preview", "save", "undo", "back"};
        for (String action : actions) commands.offer(action);
        for (String action : actions) assertEquals(action, commands.poll());
    }

    @Test public void switchDropsQueuedWorkAndInvalidatesInFlightReply() {
        long first = commands.session();
        commands.offer("save");
        commands.offer("next");
        commands.invalidate();
        assertNotEquals(first, commands.session());
        assertNull(commands.poll());
    }
}
