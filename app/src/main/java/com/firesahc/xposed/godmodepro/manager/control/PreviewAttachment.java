package com.firesahc.xposed.godmodepro.manager.control;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.system.ErrnoException;

import com.firesahc.xposed.godmodepro.ipc.PreviewPixels;
import com.firesahc.xposed.godmodepro.preview.CapturedPreview;
import com.firesahc.xposed.godmodepro.rule.ActiveRules;
import com.firesahc.xposed.godmodepro.storage.RuleManager;

import java.io.ByteArrayOutputStream;

final class PreviewAttachment {
    private PreviewAttachment() {}

    // Runs on the controller worker, only after the authority confirms the save.
    static String store(Context context, Bundle capture, String encoded, String request) {
        Bitmap image = null;
        try {
            CapturedPreview preview = PreviewPixels.read(capture);
            if (preview == null) return "NO_IMAGE";
            image = preview.image();
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            if (!image.compress(Bitmap.CompressFormat.WEBP_LOSSY, 85, bytes)) return "ENCODE_FAILED";
            if (bytes.size() > RuleManager.MAX_PREVIEW_BYTES) {
                // Noisy screenshots can exceed the per-rule budget. Retry once at half size.
                Bitmap smaller = Bitmap.createScaledBitmap(image, Math.max(1, image.getWidth() / 2),
                        Math.max(1, image.getHeight() / 2), true);
                if (smaller != image) image.recycle();
                image = smaller;
                bytes.reset();
                if (!image.compress(Bitmap.CompressFormat.WEBP_LOSSY, 80, bytes)) return "ENCODE_FAILED";
            }
            if (bytes.size() > RuleManager.MAX_PREVIEW_BYTES) return "TOO_LARGE";
            return new RuleManager(context).attachPreview(ActiveRules.decode(encoded), bytes.toByteArray(),
                    preview.region(), request) ? "ATTACHED" : "REJECTED";
        } catch (ErrnoException | RuntimeException | OutOfMemoryError ignored) {
            // The committed rule must not be retried on an optional image failure.
            return "FAILED";
        } finally {
            if (image != null) image.recycle();
        }
    }
}
