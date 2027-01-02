package com.firesahc.xposed.godmodepro.manager.overlay;

import com.firesahc.xposed.godmodepro.manager.control.CommitFeedback;
import com.firesahc.xposed.godmodepro.ipc.CommitReceipt.Reason;
import org.junit.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

public class EditorFlightTest {
    private static final CommitFeedback saved = new CommitFeedback(false, Reason.APPLIED);
    private static final CommitFeedback conflict = new CommitFeedback(false, Reason.CONFLICT);
    private final EditorCommands commands = new EditorCommands();
    private final EditorAccess allowed = new EditorAccess(true, false, 7);

    @Test public void switchInvalidatesTheWriteButKeepsTheWorkerSlotUntilReturn() {
        var save = commands.begin("save", "original", true, 7, 10);
        assertTrue(commands.current(save, allowed));
        commands.invalidate();
        commands.offer("select");
        assertFalse(commands.current(save, allowed));
        assertTrue(commands.busy());
        commands.received(save.session(), conflict);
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
        commands.received(work.session(), saved);
        assertFalse(commands.stalled(6_000));
        assertTrue(commands.stalled(6_001));
        assertEquals(saved, commands.invalidate());
        assertFalse(commands.current(work, allowed));
        commands.received(work.session(), conflict);
        assertNull(commands.takeReceipt());
        assertTrue(commands.retire(work));
        assertFalse(commands.stalled(6_002));
    }

    @Test public void stopDuringBlockedSaveKeepsOnlyReceiptsAlreadyObserved() throws Exception {
        for (boolean confirmed : new boolean[]{false, true}) {
            var work = commands.begin("save", "A", false, 7, 100);
            var waiting = new CountDownLatch(1);
            var resume = new CountDownLatch(1);
            var worker = new FutureTask<>(() -> {
                if (confirmed) commands.received(work.session(), saved);
                waiting.countDown(); // blocked during capture or after confirmation, before reset
                assertTrue(resume.await(5, TimeUnit.SECONDS));
                assertFalse(commands.current(work, allowed));
                commands.received(work.session(), conflict);
                return null;
            });
            new Thread(worker).start();
            try {
                assertTrue(waiting.await(5, TimeUnit.SECONDS));
                assertTrue(commands.stalled(6101));
                assertEquals(confirmed ? saved : null, commands.invalidate());
            } finally {
                resume.countDown();
            }
            worker.get(5, TimeUnit.SECONDS);
            assertTrue(commands.retire(work));
            assertNull(commands.takeReceipt());
        }
    }

    @Test public void queuedGestureCannotSuppressReceiptOrCrossASelectionChange() {
        var save = commands.begin("save", "A", true, 7, 1);
        commands.offer("seek:1:1");
        commands.offer("finish:1:2");
        commands.offer("next");
        commands.offer("seek:2:3");
        commands.offer("seek:2:4");
        commands.received(save.session(), saved);
        assertEquals("finish:1:2", commands.poll());
        assertEquals("next", commands.poll());
        assertEquals(saved, commands.invalidate());
        assertNull(commands.poll());
        assertTrue(commands.retire(save));
        assertNull(commands.takeReceipt());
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
