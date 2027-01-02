package com.firesahc.xposed.godmodepro.manager.overlay;

import org.junit.Test;
import static com.firesahc.xposed.godmodepro.manager.overlay.EditorPages.Panel.*;
import static org.junit.Assert.*;

public class EditorPagesTest {
    private final EditorPages pages = new EditorPages();

    @Test public void childPickersReturnOnlyToTheirOwnParentFilters() {
        assertTrue(EditorPages.parentOf("elements", null, "ELEMENT_DESCENDANT"));
        assertTrue(EditorPages.parentOf("evidence", "WINDOW_ELEMENT", "WINDOW_DESCENDANT"));
        assertFalse(EditorPages.parentOf("elements", null, "WINDOW_DESCENDANT"));
        assertFalse(EditorPages.parentOf("evidence", "WINDOW_ELEMENT", "ELEMENT_DESCENDANT"));
        assertFalse(EditorPages.parentOf("evidence", "WINDOW_DESCENDANT", "WINDOW_DESCENDANT"));
        assertFalse(EditorPages.parentOf("windows", null, "WINDOW_ELEMENT"));
    }

    @Test public void onlyWindowPickerEditsRecognitionAndCloseOnlySummarizesIt() {
        assertEquals(EditorPages.Recognition.EDIT, EditorPages.recognition("windows", true));
        assertEquals(EditorPages.Recognition.SUMMARY, EditorPages.recognition("whole", true));
        assertEquals(EditorPages.Recognition.HIDDEN, EditorPages.recognition("windows", false));
        assertEquals(EditorPages.Recognition.HIDDEN, EditorPages.recognition("whole", false));
        assertEquals(EditorPages.Recognition.HIDDEN, EditorPages.recognition("evidence", true));
    }

    @Test public void windowDetailsAreReadOnlyAndReturnToEachOriginAtItsScrollPosition() {
        for (String page : new String[]{"windows", "whole"}) {
            var origin = pages.windowMode(page, true);
            assertEquals(0, pages.navigate(WINDOW_DETAILS, 73));
            assertEquals(EditorPages.Recognition.DETAILS, pages.windowMode(page, true));
            assertFalse(pages.windowMode(page, true).canEnter(true, false));
            assertEquals(EditorPages.Recognition.HIDDEN, pages.windowMode(page, false));
            assertEquals(73, pages.navigate(MAIN, 140));
            assertEquals(origin, pages.windowMode(page, true));
            assertEquals(0, pages.navigate(DETAILS, 120));
            assertEquals(0, pages.navigate(MAIN, 40));
        }
    }

    @Test public void hiddenFeedbackPanelsLeaveReceiptsForToast() {
        assertTrue(EditorPages.feedbackVisible("windows", MAIN, false));
        assertFalse(EditorPages.feedbackVisible("windows", WINDOW_DETAILS, true));
        assertFalse(EditorPages.feedbackVisible("evidence", MAIN, true));
        assertFalse(EditorPages.feedbackVisible("elements", DETAILS, false));
        assertTrue(EditorPages.feedbackVisible("elements", DETAILS, true));
    }

    @Test public void elementConditionsDoNotExposeWindowRecognition() {
        pages.open(CONDITIONS);
        assertEquals(EditorPages.Recognition.HIDDEN, EditorPages.recognition("elements", true));
        assertEquals(CONDITIONS, pages.panel());
    }

    @Test public void onlyAReadyWindowWithoutInvalidEvidenceAllowsEitherAction() {
        assertTrue(EditorPages.Recognition.EDIT.canEnter(true, false));
        assertFalse(EditorPages.Recognition.EDIT.canEnter(false, false));
        assertFalse(EditorPages.Recognition.EDIT.canEnter(true, true));
        assertFalse(EditorPages.Recognition.EDIT.canEnter(false, true));
        assertFalse(EditorPages.Recognition.SUMMARY.canEnter(true, false));
        assertFalse(EditorPages.Recognition.HIDDEN.canEnter(true, false));
    }

    @Test public void localTextInputRetainsScrollUntilLeavingConditions() {
        pages.open(CONDITIONS);
        pages.rememberScroll(60);
        assertEquals(60, pages.scroll());
        pages.open(MAIN);
        assertEquals(MAIN, pages.panel());
        assertEquals(0, pages.scroll());
        pages.open(CONDITIONS);
        assertEquals(0, pages.scroll());
    }

    @Test public void descendantConditionsDoNotReplaceTargetConditionScroll() {
        pages.open(CONDITIONS);
        pages.rememberDescendantOrigin(90);
        assertEquals(0, pages.remotePage(false));
        assertEquals(MAIN, pages.panel());
        pages.open(CONDITIONS);
        pages.rememberScroll(30);
        assertEquals(30, pages.scroll());
        assertEquals(90, pages.remotePage(true));
        assertEquals(CONDITIONS, pages.panel());
    }
}
