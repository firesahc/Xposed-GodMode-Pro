package com.firesahc.xposed.godmodepro.ipc;

import org.junit.Test;
import static org.junit.Assert.*;

public class PreviewPixelsTest {
    @Test public void acceptsOnlyTightlyPackedArgb() {
        assertTrue(PreviewPixels.valid(1, 1, 4));
        assertTrue(PreviewPixels.valid(1024, 1024, 4194304));
        assertFalse(PreviewPixels.valid(20, 32, 2561));
        assertFalse(PreviewPixels.valid(20, 32, 2559));
    }

    @Test public void rejectsInvalidBoundsBeforeMultiplication() {
        assertFalse(PreviewPixels.valid(0, 10, 0));
        assertFalse(PreviewPixels.valid(-1, -1, 4));
        assertFalse(PreviewPixels.valid(1025, 1, 4100));
        assertFalse(PreviewPixels.valid(Integer.MAX_VALUE, Integer.MAX_VALUE, 4));
    }
}
