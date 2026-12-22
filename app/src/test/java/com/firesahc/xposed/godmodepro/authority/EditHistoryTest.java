package com.firesahc.xposed.godmodepro.authority;

import org.junit.Test;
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
        session.forget("unrelated");
        assertTrue(session.canUndo());
        session.forget("b");
        assertFalse(session.canUndo());
        assertTrue(session.committed("2"));
        assertThrows(IllegalStateException.class, () -> session.prepare("3", null));
    }
}
