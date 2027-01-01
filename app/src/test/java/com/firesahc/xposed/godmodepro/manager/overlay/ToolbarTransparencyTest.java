package com.firesahc.xposed.godmodepro.manager.overlay;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class ToolbarTransparencyTest {
    @Test public void zeroIsOpaqueAndHigherValuesShowMoreOfTheHost() {
        assertEquals(1f, EditorSettings.toolbarAlpha(0), 0f);
        assertEquals(0.55f, EditorSettings.toolbarAlpha(45), 0f);
        assertEquals(0.30f, EditorSettings.toolbarAlpha(70), 0f);
    }

    @Test public void invalidPreferencesCannotMakeTheToolbarInvisible() {
        assertEquals(1f, EditorSettings.toolbarAlpha(Integer.MIN_VALUE), 0f);
        assertEquals(0.30f, EditorSettings.toolbarAlpha(Integer.MAX_VALUE), 0f);
    }
}
