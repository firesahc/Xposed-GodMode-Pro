package com.firesahc.xposed.godmodepro.runtime.editor;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.view.View;

import com.firesahc.xposed.godmodepro.preview.CapturedPreview;
import com.firesahc.xposed.godmodepro.preview.PreviewRegion;

/** Capture one window and its target in the same UI-thread pass, before applying the rule. */
final class PreviewCapture {
    private static final int MAX_EDGE = 1024;

    private PreviewCapture() {}

    record Size(int width, int height) {}

    static Size sizeFor(int width, int height) {
        if (width <= 0 || height <= 0) return null;
        double scale = Math.min(1d, (double) MAX_EDGE / Math.max(width, height));
        return new Size(Math.max(1, (int) Math.round(width * scale)),
                Math.max(1, (int) Math.round(height * scale)));
    }

    static PreviewRegion regionFor(int width, int height, int left, int top, int right, int bottom) {
        left = Math.max(0, left);
        top = Math.max(0, top);
        right = Math.min(width, right);
        bottom = Math.min(height, bottom);
        if (left >= right || top >= bottom) return null;
        return new PreviewRegion(PreviewRegion.Kind.CONTEXT, (float) left / width, (float) top / height,
                (float) right / width, (float) bottom / height);
    }

    /** The preview can have hidden the target by now. Only re-check window membership. */
    static CapturedPreview validated(View root, View target, CapturedPreview preview) {
        if (preview == null) return null;
        try {
            if (target.isAttachedToWindow() && target.getRootView() == root) return preview;
        } catch (RuntimeException | LinkageError | OutOfMemoryError | StackOverflowError | AssertionError ignored) {
            // The host may have detached or changed its hierarchy.
        }
        preview.image().recycle();
        return null;
    }

    static CapturedPreview draw(View root, View target, boolean whole, Drawable outline) {
        try {
            if (!target.isAttachedToWindow() || target.getRootView() != root
                    || !target.isShown() || target.getAlpha() <= 0) return null;
            Rect area = new Rect();
            Rect visible = new Rect();
            // Both rectangles use root coordinates, including for independent popups.
            if (root.getGlobalVisibleRect(area) && area.intersect(0, 0, root.getWidth(), root.getHeight())
                    && target.getGlobalVisibleRect(visible)) {
                PreviewRegion region = whole ? PreviewRegion.WINDOW : regionFor(area.width(), area.height(),
                        visible.left - area.left, visible.top - area.top,
                        visible.right - area.left, visible.bottom - area.top);
                if (region != null) {
                    CapturedPreview result = render(root, area, region, outline);
                    if (result != null) return result;
                }
            }

            // A sibling can reject software drawing even when the selected view renders correctly.
            if (whole || target == root || !target.getLocalVisibleRect(area)
                    || !area.intersect(0, 0, target.getWidth(), target.getHeight())) return null;
            return render(target, area, PreviewRegion.TARGET, outline);
        } catch (RuntimeException | LinkageError | OutOfMemoryError | StackOverflowError | AssertionError ignored) {
            return null;
        }
    }

    private static CapturedPreview render(View target, Rect area, PreviewRegion region, Drawable outline) {
        Bitmap image = null;
        try {
            Size size = sizeFor(area.width(), area.height());
            if (size == null) return null;
            image = Bitmap.createBitmap(size.width(), size.height(), Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(image);
            canvas.scale((float) size.width() / area.width(), (float) size.height() / area.height());
            canvas.translate(-area.left - target.getScrollX(), -area.top - target.getScrollY());
            // The picker is detached before selection. The outline belongs to the root overlay.
            Rect bounds = outline.copyBounds();
            try {
                outline.setBounds(0, 0, 0, 0);
                target.draw(canvas);
            } finally {
                outline.setBounds(bounds);
            }
            return new CapturedPreview(image, region);
        } catch (RuntimeException | LinkageError | OutOfMemoryError | StackOverflowError | AssertionError ignored) {
            // A host view can reject software drawing. The rule is still useful without an image.
            if (image != null) image.recycle();
            return null;
        }
    }
}
