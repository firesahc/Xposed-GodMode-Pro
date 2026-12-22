package com.firesahc.xposed.godmodepro.runtime.editor;

import com.firesahc.xposed.godmodepro.preview.PreviewRegion;
import org.junit.Test;

import static org.junit.Assert.*;

public class PreviewCaptureTest {
    @Test public void limitsBothOrientationsWithoutUpscaling() {
        assertEquals(new PreviewCapture.Size(512, 1024), PreviewCapture.sizeFor(2000, 4000));
        assertEquals(new PreviewCapture.Size(1024, 512), PreviewCapture.sizeFor(4000, 2000));
        assertEquals(new PreviewCapture.Size(200, 31), PreviewCapture.sizeFor(200, 31));
        assertEquals(new PreviewCapture.Size(1, 1024), PreviewCapture.sizeFor(1, Integer.MAX_VALUE));
        assertNull(PreviewCapture.sizeFor(-1, 1));
        assertNull(PreviewCapture.sizeFor(30, 0));
    }

    @Test public void regionIsIndependentOfEncodedSize() {
        PreviewRegion expected = new PreviewRegion(PreviewRegion.Kind.CONTEXT, .1f, .25f, .9f, .35f);
        assertEquals(expected, PreviewCapture.regionFor(1080, 2400, 108, 600, 972, 840));
        assertEquals(expected, PreviewCapture.regionFor(360, 800, 36, 200, 324, 280));
    }

    @Test public void clipsPartiallyVisibleTargetsAndRejectsEmptyRegions() {
        assertEquals(new PreviewRegion(PreviewRegion.Kind.CONTEXT, 0f, 0f, 1f, .25f),
                PreviewCapture.regionFor(300, 800, -40, -50, 400, 200));
        assertNull(PreviewCapture.regionFor(300, 800, 300, 0, 400, 200));
        assertNull(PreviewCapture.regionFor(300, 800, 0, 0, 20, 0));
        assertNull(PreviewCapture.regionFor(0, 800, 0, 0, 20, 40));
    }
}
