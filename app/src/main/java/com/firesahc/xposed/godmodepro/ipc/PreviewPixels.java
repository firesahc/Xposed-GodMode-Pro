package com.firesahc.xposed.godmodepro.ipc;

import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.SharedMemory;
import android.system.ErrnoException;
import android.system.OsConstants;
import com.firesahc.xposed.godmodepro.preview.CapturedPreview;
import com.firesahc.xposed.godmodepro.preview.PreviewRegion;
import java.nio.ByteBuffer;

/** Optional ARGB pixels in a capture reply. No file paths or compressed input from hosts. */
public final class PreviewPixels {
    public static final String SUPPORTED = "supportsRulePreviews";
    public static final String CAPTURE = "captureWithImage";
    public static final String PREVIEW = "previewWithImage";
    public static final String RANGE = "previewRangeWithImage";
    private static final String PIXELS = "previewPixels";
    private static final String WIDTH = "previewWidth";
    private static final String HEIGHT = "previewHeight";

    private static final String KIND = "previewKind";
    private static final String BOUNDS = "previewBounds";

    private PreviewPixels() {}

    private static PreviewRegion region(Bundle reply) {
        return decodeRegion(reply.getString(KIND), reply.getFloatArray(BOUNDS));
    }

    static PreviewRegion decodeRegion(String kind, float[] bounds) {
        if (kind == null || bounds == null || bounds.length != 4)
            throw new IllegalArgumentException("Incomplete preview");
        return new PreviewRegion(PreviewRegion.Kind.valueOf(kind),
                bounds[0], bounds[1], bounds[2], bounds[3]);
    }

    static boolean valid(int w, int h, int bytes) {
        return w > 0 && w <= 1024 && h > 0 && h <= 1024 && bytes == w * h * 4;
    }

    /** Consumes image. Both processes close their handle independently. */
    public static void put(Bundle reply, CapturedPreview preview) {
        if (preview == null) return;
        Bitmap image = preview.image();
        SharedMemory memory = null;
        try {
            int w = image.getWidth(), h = image.getHeight();
            if (image.getConfig() != Bitmap.Config.ARGB_8888 || !valid(w, h, image.getByteCount())) return;
            memory = SharedMemory.create("rule-preview", image.getByteCount());
            ByteBuffer buffer = memory.mapReadWrite();
            try {
                image.copyPixelsToBuffer(buffer);
            } finally {
                SharedMemory.unmap(buffer);
            }
            if (!memory.setProtect(OsConstants.PROT_READ)) return;
            PreviewRegion region = preview.region();
            reply.putString(KIND, region.kind().name());
            reply.putFloatArray(BOUNDS, new float[]{region.left(), region.top(), region.right(), region.bottom()});
            reply.putInt(WIDTH, w);
            reply.putInt(HEIGHT, h);
            reply.putParcelable(PIXELS, memory);
            memory = null;
        } catch (ErrnoException | RuntimeException | OutOfMemoryError ignored) {
            // Rule data remains usable without a preview.
        } finally {
            if (memory != null) memory.close();
            image.recycle();
        }
    }

    @SuppressWarnings("deprecation")
    private static SharedMemory handle(Bundle reply) {
        return reply.getParcelable(PIXELS);
    }

    /** Null means no attachment. A partial or invalid payload is a transport error.
     * The caller recycles the independent bitmap and closes the borrowed reply separately. */
    public static CapturedPreview read(Bundle reply) throws ErrnoException {
        if (!reply.containsKey(PIXELS) && !reply.containsKey(WIDTH) && !reply.containsKey(HEIGHT)
                && !reply.containsKey(KIND) && !reply.containsKey(BOUNDS)) return null;
        SharedMemory memory = handle(reply);
        int w = reply.getInt(WIDTH), h = reply.getInt(HEIGHT);
        if (memory == null || !valid(w, h, memory.getSize()))
            throw new IllegalArgumentException("Invalid preview pixels");
        PreviewRegion placement = region(reply);
        Bitmap image = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        try {
            ByteBuffer buffer = memory.mapReadOnly();
            try {
                image.copyPixelsFromBuffer(buffer);
            } finally {
                SharedMemory.unmap(buffer);
            }
            return new CapturedPreview(image, placement);
        } catch (ErrnoException | RuntimeException | Error failure) {
            image.recycle();
            throw failure;
        }
    }

    public static void close(Bundle reply) {
        if (reply == null) return;
        try {
            SharedMemory memory = handle(reply);
            if (memory != null) memory.close();
        } catch (RuntimeException ignored) {
            // A malformed reply is not a usable preview.
        }
    }
}
