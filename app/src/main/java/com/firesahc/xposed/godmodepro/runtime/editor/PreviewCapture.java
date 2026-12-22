package com.firesahc.xposed.godmodepro.runtime.editor;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.text.InputType;
import android.text.method.PasswordTransformationMethod;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.WebView;
import android.widget.EditText;
import android.widget.TextView;

import java.util.ArrayDeque;

/** Optional, main-thread capture of the selected view only. Never read the display. */
final class PreviewCapture {
    private static final int MAX_EDGE = 1024;
    private static final int MAX_VIEWS = 2048;

    private PreviewCapture() {}

    record Size(int width, int height) {}

    static Size sizeFor(int width, int height) {
        if (width <= 0 || height <= 0) return null;
        double scale = Math.min(1d, (double) MAX_EDGE / Math.max(width, height));
        return new Size(Math.max(1, (int) Math.round(width * scale)),
                Math.max(1, (int) Math.round(height * scale)));
    }

    static boolean password(int type) {
        int kind = type & InputType.TYPE_MASK_CLASS;
        int variation = type & InputType.TYPE_MASK_VARIATION;
        return (kind == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD)
                || (kind == InputType.TYPE_CLASS_TEXT && (variation == InputType.TYPE_TEXT_VARIATION_PASSWORD
                || variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                || variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD));
    }

    private static boolean sensitive(View view) {
        if (Build.VERSION.SDK_INT >= 35 && view.getContentSensitivity() == View.CONTENT_SENSITIVITY_SENSITIVE)
            return true;
        if (Build.VERSION.SDK_INT >= 34 && view.isAccessibilityDataSensitive()) return true;
        if (view instanceof EditText || view.onCheckIsTextEditor() || view instanceof WebView
                || view instanceof TextureView || view instanceof SurfaceView) return true;
        return view instanceof TextView text && (password(text.getInputType())
                || text.getTransformationMethod() instanceof PasswordTransformationMethod);
    }

    private static boolean secure(WindowManager.LayoutParams params) {
        return (params.flags & WindowManager.LayoutParams.FLAG_SECURE) != 0;
    }

    /** Also check the underlying Activity: popup windows can have independent flags. */
    private static boolean permitted(View root, View target) {
        if (!target.isAttachedToWindow() || target.getRootView() != root
                || !(root.getLayoutParams() instanceof WindowManager.LayoutParams params)
                || secure(params)) return false;
        Context context = root.getContext();
        for (int depth = 0; context instanceof ContextWrapper wrapper; depth++) {
            if (depth >= 32) return false;
            if (context instanceof Activity activity) {
                if (secure(activity.getWindow().getAttributes())) return false;
                break;
            }
            context = wrapper.getBaseContext();
        }
        int remaining = MAX_VIEWS;
        for (View ancestor = target; ancestor != root; ) {
            if (!(ancestor.getParent() instanceof View parent) || --remaining < 0 || sensitive(parent))
                return false;
            ancestor = parent;
        }
        ArrayDeque<View> work = new ArrayDeque<>();
        work.push(target);
        while (!work.isEmpty()) {
            View view = work.pop();
            if (--remaining < 0 || sensitive(view)) return false;
            if (view instanceof ViewGroup group) {
                int count = group.getChildCount();
                if (count > remaining - work.size()) return false;
                for (int i = 0; i < count; i++) {
                    View child = group.getChildAt(i);
                    if (child.getVisibility() == View.VISIBLE) work.push(child);
                }
            }
        }
        return true;
    }

    /** Re-check protection at handoff, including when preview temporarily hid the target. */
    static Bitmap validated(View root, View target, Bitmap image) {
        if (image == null) return null;
        try {
            if (permitted(root, target)) return image;
        } catch (RuntimeException | LinkageError | OutOfMemoryError | StackOverflowError | AssertionError ignored) {
            // The host may have detached or changed its hierarchy.
        }
        image.recycle();
        return null;
    }

    static Bitmap draw(View root, View target, Drawable outline) {
        Bitmap image = null;
        try {
            Rect area = new Rect();
            if (!target.isShown() || target.getAlpha() <= 0 || !target.getLocalVisibleRect(area)
                    || !area.intersect(0, 0, target.getWidth(), target.getHeight())
                    || !permitted(root, target)) return null;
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
            return image;
        } catch (RuntimeException | LinkageError | OutOfMemoryError | StackOverflowError | AssertionError ignored) {
            // A host view can reject software drawing. The rule is still useful without an image.
            if (image != null) image.recycle();
            return null;
        }
    }
}
