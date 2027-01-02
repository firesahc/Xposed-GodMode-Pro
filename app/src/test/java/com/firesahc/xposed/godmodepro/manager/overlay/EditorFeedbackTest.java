package com.firesahc.xposed.godmodepro.manager.overlay;

import com.firesahc.xposed.godmodepro.manager.overlay.EditorFeedback.Result;

import org.junit.Test;
import com.firesahc.xposed.godmodepro.R;

import static com.firesahc.xposed.godmodepro.manager.overlay.EditorRange.*;
import static org.junit.Assert.*;

public class EditorFeedbackTest {
    @Test public void candidatesAreNotTargetsUntilSelectionIsValid() {
        assertEquals(R.string.match_many, new Result(3, 0, 0, 0, false, false, UNIQUE, false).template("op:gone"));
        assertEquals(R.string.match_missing, new Result(1, 0, 0, 0, false, false, UNIQUE, false).template(null));
        assertEquals(R.string.match_anchor_missing, new Result(3, 1, 1, 0, false, false, ROOT, true).template(null));
        assertEquals(R.string.match_unreadable, new Result(3, 1, 0, 2, false, false, ELEMENT, true).template(null));
    }

    @Test public void uniqueRemovalDoesNotRequirePreviewButModificationDoes() {
        assertEquals(R.string.match_one, new Result(1, 1, 0, 0, true, false, UNIQUE, false).template("op:gone"));
        assertEquals(R.string.match_hidden, new Result(1, 1, 0, 0, true, true, UNIQUE, false).template("op:gone"));
        assertEquals(R.string.match_preview, new Result(1, 1, 0, 0, true, false, UNIQUE, true).template("op:modify:payload"));
    }

    @Test public void feedReportsDistinctTargetsAndSkippedCardsEvenWhilePreviewing() {
        var cards = new Result(4, 2, 1, 0, true, false, ROOT, true);
        assertEquals(R.string.match_cards, cards.unit());
        assertEquals(1, cards.ambiguous());
        assertEquals(R.string.match_preview, cards.template("op:gone"));
        assertEquals(R.string.match_choose, cards.template(null));
        var preview = new Result(4, 2, 1, 0, true, true, ROOT, true);
        assertEquals(R.string.match_hidden, preview.template("op:gone"));
        assertEquals(R.string.match_preview, new Result(2, 2, 0, 0, true, false, ELEMENT, true).template("op:gone"));
    }

    @Test public void locatedWithoutOperationIsNotAMissingMatch() {
        var located = new Result(1, 1, 0, 0, true, false, UNIQUE, false);
        assertEquals(R.string.match_choose, located.template(null));
    }

    @Test public void modificationPreviewDoesNotReportHiddenTargets() {
        var preview = new Result(2, 2, 0, 0, true, true, ELEMENT, true);
        assertEquals(R.string.match_modified, preview.template("op:modify:payload"));
        assertEquals(R.string.match_hidden, preview.template("op:invisible"));
    }

    @Test public void receiptPresenceIsSeparateFromSeverity() {
        assertTrue(EditorFeedback.hasReceipt("CONFIRMED"));
        assertTrue(EditorFeedback.hasReceipt("REJECTED"));
        assertTrue(EditorFeedback.hasReceipt("UNKNOWN"));
        assertFalse(EditorFeedback.hasReceipt(null));
        assertFalse(EditorFeedback.hasReceipt("invalid"));
        assertFalse(EditorFeedback.isWarningMessage("CONFIRMED", "INFO"));
        assertTrue(EditorFeedback.isWarningMessage("CONFIRMED", "WARNING"));
        assertTrue(EditorFeedback.isWarningMessage("REJECTED", "INFO"));
        assertTrue(EditorFeedback.isWarningMessage("UNKNOWN", "INFO"));
        assertTrue(EditorFeedback.isWarningMessage("invalid", "INFO"));
    }

    @Test public void ordinaryMessagesUseStructuredKindsAndUnknownKindsWarn() {
        assertFalse(EditorFeedback.isWarningMessage(null, "INFO"));
        assertFalse(EditorFeedback.isWarningMessage(null, "PREVIEW"));
        assertTrue(EditorFeedback.isWarningMessage(null, "WARNING"));
        assertTrue(EditorFeedback.isWarningMessage(null, null));
        assertTrue(EditorFeedback.isWarningMessage(null, "other"));
    }
}
