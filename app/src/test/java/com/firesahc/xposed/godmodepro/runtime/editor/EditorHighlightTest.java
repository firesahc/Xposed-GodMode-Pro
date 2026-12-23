package com.firesahc.xposed.godmodepro.runtime.editor;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class EditorHighlightTest {
    @Test public void keepsRequestedStrokeForFullWindowAndNormalControls() {
        assertEquals(9, EditorHighlight.strokeFor(9, 1080, 2400));
        assertEquals(6, EditorHighlight.strokeFor(6, 96, 36));
    }

    @Test public void thinAndPartiallyClippedControlsKeepNonemptyFill() {
        assertEquals(2, EditorHighlight.strokeFor(9, 3, 300));
        assertEquals(1, EditorHighlight.strokeFor(9, 300, 2));
        assertEquals(0, EditorHighlight.strokeFor(9, 1, 200));
        assertEquals(0, EditorHighlight.strokeFor(9, 200, 1));
    }
}
