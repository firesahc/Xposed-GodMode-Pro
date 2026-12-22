package com.firesahc.xposed.godmodepro.runtime.editor;

import android.text.InputType;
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

    @Test public void excludesPasswordsEvenWithAdditionalFlags() {
        for (int variation : new int[] {InputType.TYPE_TEXT_VARIATION_PASSWORD,
                InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD}) {
            assertTrue(PreviewCapture.password(InputType.TYPE_CLASS_TEXT | variation
                    | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS));
        }
        assertTrue(PreviewCapture.password(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD));
        assertFalse(PreviewCapture.password(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI));
        assertFalse(PreviewCapture.password(InputType.TYPE_CLASS_NUMBER));
    }
}
