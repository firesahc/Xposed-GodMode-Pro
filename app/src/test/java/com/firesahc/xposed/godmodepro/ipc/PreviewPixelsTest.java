package com.firesahc.xposed.godmodepro.ipc;

import com.firesahc.xposed.godmodepro.preview.PreviewRegion;
import org.junit.Test;
import static org.junit.Assert.*;

public class PreviewPixelsTest {
    @Test public void requiresExplicitPlacement() {
        assertThrows(IllegalArgumentException.class, () -> PreviewPixels.decodeRegion(null, null));
        assertEquals(PreviewRegion.TARGET, PreviewPixels.decodeRegion("TARGET", new float[]{0,0,1,1}));
        assertEquals(PreviewRegion.WINDOW, PreviewPixels.decodeRegion("WINDOW", new float[]{0,0,1,1}));
        assertEquals(new PreviewRegion(PreviewRegion.Kind.CONTEXT, .1f, 0, .7f, 1),
                PreviewPixels.decodeRegion("CONTEXT", new float[]{.1f, 0, .7f, 1}));
    }

    @Test public void rejectsInvalidPlacement() {
        for (float[] box : new float[][] {null, {}, {0,0,1}, {0,0,0,1}, {0,1,1,0},
                {-1,0,1,1}, {0,0,2,1}, {0,0,Float.NaN,1}, {0,0,1,Float.POSITIVE_INFINITY}}) {
            assertThrows(IllegalArgumentException.class, () -> PreviewPixels.decodeRegion("CONTEXT", box));
        }
        for (String kind : new String[]{null, "OTHER", "TARGET", "WINDOW"}) {
            assertThrows(IllegalArgumentException.class,
                    () -> PreviewPixels.decodeRegion(kind, new float[]{0,0,.5f,1}));
        }
    }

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
