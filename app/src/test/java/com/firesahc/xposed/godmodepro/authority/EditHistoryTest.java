package com.firesahc.xposed.godmodepro.authority;

import org.junit.Test;
import java.util.Set;
import static org.junit.Assert.*;

public class EditHistoryTest {
    @Test public void retryUndoDoesNotConsumePreviousSave() {
        EditHistory session = new EditHistory();
        session.accept(session.prepare("1","first"), "a");
        session.accept(session.prepare("2","second"), "b");
        EditHistory.Mutation undo = session.prepare("3",null);
        assertEquals("b", undo.remove());
        session.accept(undo, "b");
        session.accept(session.prepare("3",null), "b");
        assertEquals("a", session.prepare("4",null).remove());
        assertThrows(IllegalArgumentException.class, () -> session.prepare("3", "other"));
    }

    @Test public void failedWriteAndNewSessionCannotUndo() {
        EditHistory session = new EditHistory();
        var save = session.prepare("1","first");
        assertFalse(session.canUndo());
        session.accept(save, "a");
        assertThrows(IllegalStateException.class, () -> session.accept(session.prepare("2", null), "b"));
        assertTrue(session.canUndo());
        assertThrows(IllegalStateException.class, () -> new EditHistory().prepare("undo", null));
    }

    @Test public void managerChangeCannotRedirectPendingUndo() {
        EditHistory session = new EditHistory();
        session.accept(session.prepare("1", "first"), "a");
        session.accept(session.prepare("2", "second"), "b");
        session.forget(Set.of("unrelated"));
        assertTrue(session.canUndo());
        session.forget(Set.of("b"));
        assertFalse(session.canUndo());
        assertTrue(session.committed("2"));
        assertThrows(IllegalStateException.class, () -> session.prepare("3", null));
    }

    @Test public void batchChangingBuriedSaveClearsUndoButKeepsReceiptsAcrossLaterSaves() {
        EditHistory session = new EditHistory();
        session.accept(session.prepare("1", "first"), "a");
        session.accept(session.prepare("2", "second"), "b");
        session.accept(session.prepare("3", "third"), "c");
        session.accept(session.prepare("4", null), "c");
        session.forget(Set.of("c", "unrelated"));
        assertEquals("b", session.prepare("pending", null).remove());
        session.forget(Set.of("unrelated", "a"));
        assertFalse(session.canUndo());
        session.accept(session.prepare("1", "first"), "a");
        assertFalse(session.canUndo());
        session.accept(session.prepare("5", "later"), "d");
        session.accept(session.prepare("4", null), "c");
        assertEquals("d", session.prepare("6", null).remove());
    }

    @Test public void focusBlocksNewDispatchButNotAnOwnedReceipt() {
        EditHistory history = new EditHistory();
        var save = history.new Attempt(history.prepare("1", "first"));
        save.admit(true);
        assertThrows(SecurityException.class, () -> save.admit(false));
        save.confirm(true, "a");
        assertTrue(history.canUndo());
        var undo = history.new Attempt(history.prepare("2", null));
        undo.admit(true);
        undo.confirm(false, "a");
        assertFalse(history.committed("2"));
        assertFalse(undo.uncertain());
    }

    @Test public void preSendCancellationAndExplicitRejectionKeepHistory() {
        EditHistory history = new EditHistory();
        history.accept(history.prepare("1", "first"), "a");
        var save = history.new Attempt(history.prepare("2", "duplicate"));
        assertThrows(SecurityException.class, () -> save.admit(false));
        save.abandon();
        assertTrue(history.canUndo());
        save.admit(true);
        save.reject();
        save.abandon();
        assertTrue(history.canUndo());
        assertFalse(history.committed("2"));
    }

    @Test public void lostReplyCannotRedirectUndoEvenWhenRetryRefused() {
        for (boolean sentAgain : new boolean[]{false, true}) {
            EditHistory history = new EditHistory();
            history.accept(history.prepare("1", "first"), "a");
            var undo = history.new Attempt(history.prepare("2", null));
            undo.admit(true);
            if (sentAgain) {
                undo.admit(true);
                undo.reject();
            } else assertThrows(SecurityException.class, () -> undo.admit(false));
            assertTrue(undo.uncertain());
            undo.abandon();
            assertFalse(history.canUndo());
            assertTrue(history.committed("1"));
            history.accept(history.prepare("3", "later"), "b");
            assertThrows(IllegalStateException.class, () -> history.prepare("2", null));
            assertEquals("b", history.prepare("4", null).remove());
        }
    }

    @Test public void replayReceiptSettlesBothSendsOnce() {
        EditHistory history = new EditHistory();
        history.accept(history.prepare("1", "first"), "a");
        history.accept(history.prepare("2", "second"), "b");
        var undo = history.new Attempt(history.prepare("3", null));
        undo.admit(true);
        undo.admit(true);
        undo.confirm(true, "b");
        assertFalse(undo.uncertain());
        assertEquals("a", history.prepare("4", null).remove());
    }
}
