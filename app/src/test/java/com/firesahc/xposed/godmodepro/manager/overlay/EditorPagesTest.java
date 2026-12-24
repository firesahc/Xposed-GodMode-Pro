package com.firesahc.xposed.godmodepro.manager.overlay;

import org.junit.Test;
import static com.firesahc.xposed.godmodepro.manager.overlay.EditorPages.Panel.*;
import static org.junit.Assert.*;

public class EditorPagesTest {
    private final EditorPages pages = new EditorPages();

    @Test public void evidenceReturnsToConditionsEvenAcrossHeartbeats() {
        pages.open(CONDITIONS);
        pages.transition("elements", "evidence", false, 96);
        pages.transition("evidence", "evidence", false, 0);
        pages.transition("evidence", "elements", false, 0);
        assertEquals(CONDITIONS, pages.panel());
        assertEquals(96, pages.scroll());
    }

    @Test public void wholeWindowEvidenceNeverOpensElementConditions() {
        pages.transition("whole", "evidence", false, 32);
        pages.transition("evidence", "whole", false, 0);
        assertEquals(MAIN, pages.panel());
    }

    @Test public void targetAndWindowLossClearLocalPanels() {
        pages.open(DETAILS);
        pages.transition("elements", "elements", true, 0);
        assertEquals(MAIN, pages.panel());
        pages.open(CONDITIONS);
        pages.transition("elements", "evidence", false, 60);
        pages.transition("evidence", "windows", false, 0);
        assertEquals(MAIN, pages.panel());
        assertEquals(0, pages.scroll());
    }

    @Test public void ordinaryUpdatesKeepTheCurrentPage() {
        pages.open(RANGE);
        pages.transition("elements", "elements", false, 0);
        assertEquals(RANGE, pages.panel());
        pages.open(MAIN);
        assertEquals(0, pages.scroll());
    }
}
