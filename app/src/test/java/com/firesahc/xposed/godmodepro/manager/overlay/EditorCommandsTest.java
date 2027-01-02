package com.firesahc.xposed.godmodepro.manager.overlay;

import com.firesahc.xposed.godmodepro.manager.control.CommitFeedback;
import com.firesahc.xposed.godmodepro.ipc.CommitReceipt.Reason;
import org.junit.Test;
import com.firesahc.xposed.godmodepro.manager.overlay.EditorCommands.ImageRequest.Recovery;

import static org.junit.Assert.*;

public class EditorCommandsTest {
    private static final CommitFeedback saved = new CommitFeedback(false, Reason.APPLIED);
    private static final CommitFeedback conflict = new CommitFeedback(false, Reason.CONFLICT);
    private static final CommitFeedback undone = new CommitFeedback(true, Reason.APPLIED);
    private static final CommitFeedback unknown = new CommitFeedback(false, Reason.UNCONFIRMED);
    @Test public void pickerCommandsCarryCoordinatesEvenWhenCancellingAnEmptySequence() {
        assertEquals("beginDescendant:701:3", EditorCommands.candidate("beginDescendant", 701, 3));
        assertEquals("clearDescendant:701:3", EditorCommands.candidate("clearDescendant", 701, 3));
        assertEquals("confirmEvidence:704:1", EditorCommands.candidate("confirmEvidence", 704, 1));
        assertEquals("cancelEvidence:704:-1", EditorCommands.candidate("cancelEvidence", 704, -1));
    }

    @Test public void evidenceConditionsBindToTheExactCandidateEvenWhenTextContainsColons() {
        String options = "text:PREFIX:10:20";
        assertEquals("evidenceCondition:701:3:text:PREFIX:10:20",
                EditorCommands.condition("evidence", 701, 3, null, null, options));
        assertEquals("evidenceCondition:701:3:parent", EditorCommands.condition("evidence", 701, 3, null, null, "parent"));
        assertEquals("condition:sample:UNIQUE:path", EditorCommands.condition("elements", 701, 3, "sample", "UNIQUE", "path"));
        assertNull(EditorCommands.condition("evidence", 701, -1, null, null, options));
        assertNull(EditorCommands.condition("windows", 701, 3, null, null, options));
    }

    private final EditorCommands commands = new EditorCommands();

    @Test public void manualChoiceAndActiveGesturesKeepTheirGrant() {
        assertEquals("targets", EditorCommands.heartbeat(true, false, false, false, false));
        assertEquals("status", EditorCommands.heartbeat(false, true, true, false, false));
        assertEquals("status", EditorCommands.heartbeat(false, false, true, true, false));
        assertEquals("status", EditorCommands.heartbeat(false, false, true, false, true));
        assertEquals("follow", EditorCommands.heartbeat(false, false, true, false, false));
        assertEquals("follow", EditorCommands.heartbeat(false, true, false, false, false));
    }

    @Test public void imageResultBelongsToOneRequestAndOneToolbarSession() {
        var pending = new EditorCommands.ImageRequest("new", commands.session());
        assertFalse(pending.accept("old", commands.session(), "stale"));
        assertTrue(pending.accept("new", commands.session(), "icon"));
        assertFalse(pending.accept("new", commands.session(), "duplicate"));
        assertEquals("icon", pending.image());
        var abandoned = new EditorCommands.ImageRequest("other", commands.session());
        commands.invalidate();
        assertFalse(abandoned.accept("other", commands.session(), "late"));
        assertNull(abandoned.image());
    }

    @Test public void cancellationCannotBeFollowedByALateImport() {
        var pending = new EditorCommands.ImageRequest("ticket", commands.session());
        assertTrue(pending.accept("ticket", commands.session(), null));
        assertFalse(pending.accept("ticket", commands.session(), "late"));
        assertNull(pending.image());
        assertEquals(Recovery.RESTORE, pending.reply(commands.session(), "ticket", null));
    }

    private EditorCommands.ImageRequest picked() {
        var request = new EditorCommands.ImageRequest("ticket", commands.session());
        assertTrue(request.accept("ticket", commands.session(), "new image"));
        return request;
    }

    @Test public void onlyOneReplyToAnAcceptedPickerCanRestoreTheOriginalSession() {
        long session = commands.session();
        var pending = new EditorCommands.ImageRequest("ticket", session);
        assertEquals(Recovery.IGNORE, pending.reply(session, "ticket", null));
        var current = picked();
        assertEquals(Recovery.RESTORE, current.reply(session, "ticket", null));
        assertEquals(Recovery.IGNORE, current.reply(session, null, "ticket"));
        var stale = picked();
        commands.invalidate();
        assertEquals(Recovery.IGNORE, stale.reply(commands.session(), "ticket", null));
    }

    @Test public void statusWrongTicketAndAmbiguousRepliesCannotRecoverAnImage() {
        long session = commands.session();
        assertEquals(Recovery.IGNORE, picked().reply(session, null, null));
        assertEquals(Recovery.IGNORE, picked().reply(session, "other", null));
        assertEquals(Recovery.IGNORE, picked().reply(session, "ticket", "ticket"));
        assertEquals(Recovery.IGNORE, picked().reply(session, "ticket", "other"));
        assertEquals(Recovery.IGNORE, picked().reply(session, null, "other"));
        assertEquals(Recovery.RESELECT, picked().reply(session, null, "ticket"));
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

    @Test public void scopeCommandsSetAnExplicitModeForTheAcknowledgedSelection() {
        String feed = EditorRange.command("id", "UNIQUE", "FEED_ELEMENT", "AVAILABLE");
        assertEquals("scope:set:id:UNIQUE:FEED_ELEMENT", feed);
        String card = EditorRange.command("id", "FEED_ELEMENT", "FEED_ROOT", "AVAILABLE");
        assertEquals("scope:set:id:FEED_ELEMENT:FEED_ROOT", card);
        assertNull(EditorRange.command("id", "FEED_ROOT", "FEED_ROOT", "AVAILABLE"));
        assertNull(EditorRange.command(null, "UNIQUE", "FEED_ROOT", "AVAILABLE"));
        assertNull(EditorRange.command("id", "UNIQUE", "FEED_ROOT", "UNSUPPORTED"));
        assertNull(EditorRange.command("id", "UNIQUE", "FEED_ELEMENT", "ROOT_SELECTED"));
        assertEquals("scope:set:id:FEED_ROOT:UNIQUE", EditorRange.command("id", "FEED_ROOT", "UNIQUE", "STALE"));
        commands.offer(feed);
        commands.offer(card);
        assertTrue(commands.hasBarrier());
        assertEquals(feed, commands.poll());
        assertEquals(card, commands.poll());
    }

    @Test public void switchDropsQueuedWorkAndInvalidatesInFlightReply() {
        long first = commands.session();
        commands.offer("save");
        commands.offer("next");
        commands.invalidate();
        assertNotEquals(first, commands.session());
        assertNull(commands.poll());
    }

    @Test public void confirmationSurvivesBlockedResetButIsConsumedOncePerSession() {
        long original = commands.session();
        commands.received(original, saved);
        commands.offer("back");
        assertTrue(commands.hasBarrier());
        assertEquals(saved, commands.takeReceipt());
        assertNull(commands.takeReceipt());
        commands.received(original, undone);
        assertEquals(undone, commands.invalidate());
        assertNull(commands.takeReceipt());
        commands.received(commands.session(), unknown);
        commands.received(original, conflict);
        assertEquals(unknown, commands.takeReceipt());
    }
}
