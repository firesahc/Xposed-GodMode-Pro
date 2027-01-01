package com.firesahc.xposed.godmodepro.manager.control;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.Bundle;
import com.firesahc.xposed.godmodepro.ipc.PreviewPixels;
import com.firesahc.xposed.godmodepro.preview.CapturedPreview;
import com.firesahc.xposed.godmodepro.preview.PreviewRegion;

/** Exercises the shared-memory boundary without writing any rules or attachments. */
public final class PreviewAttachmentSmoke {
    private PreviewAttachmentSmoke() {}

    public static void verify(Context context) throws Exception {
        Bundle reply = new Bundle();
        if (!"NO_IMAGE".equals(PreviewAttachment.store(context, reply, "", "")))
            throw new AssertionError("An absent preview is optional");
        reply.putInt("previewWidth", 4);
        if (!"FAILED".equals(PreviewAttachment.store(context, reply, "", "")))
            throw new AssertionError("A partial transfer is not an absent preview");
        PreviewRegion region = new PreviewRegion(PreviewRegion.Kind.CONTEXT, .25f, 0, .75f, 1);
        Bitmap source = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
        source.eraseColor(0xff123456);
        CapturedPreview copy = null;
        try {
            try {
                PreviewPixels.put(reply, new CapturedPreview(source, region));
                if (!source.isRecycled()) throw new AssertionError("Source was not consumed");
                copy = PreviewPixels.read(reply);
                if (copy == null || !region.equals(copy.region()))
                    throw new AssertionError("Region lost during transfer");
                reply.putInt("previewWidth", 3);
                if (!"FAILED".equals(PreviewAttachment.store(context, reply, "", "")))
                    throw new AssertionError("Pixel size mismatch was not reported");
                reply.putInt("previewWidth", 4);
                reply.putFloatArray("previewBounds", new float[]{1, 0, 0, 1});
                try {
                    CapturedPreview malformed = PreviewPixels.read(reply);
                    if (malformed != null) malformed.image().recycle();
                    throw new AssertionError("Invalid bounds accepted");
                } catch (IllegalArgumentException expected) {
                    // The controller must contain this protocol error after a confirmed save.
                }
                if (!"FAILED".equals(PreviewAttachment.store(context, reply, "", "")))
                    throw new AssertionError("Malformed attachment was not isolated");
            } finally {
                PreviewPixels.close(reply);
            }
            if (copy.image().getPixel(0, 0) != 0xff123456)
                throw new AssertionError("Pixel copy depends on the closed transport");
        } finally {
            if (copy != null) copy.image().recycle();
        }
    }
}
