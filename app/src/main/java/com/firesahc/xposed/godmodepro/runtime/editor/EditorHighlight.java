package com.firesahc.xposed.godmodepro.runtime.editor;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.view.View;

/** One non-interactive drawable in the selected window, never a sibling window or a touch layer. */
final class EditorHighlight extends GradientDrawable {
    private static final int BLUE = 0xff0075ed;
    private final Rect visible = new Rect();
    private final Paint contrast = new Paint(Paint.ANTI_ALIAS_FLAG);
    private View root;
    private int preferredStroke;
    private int stroke = -1;

    EditorHighlight() {
        contrast.setStyle(Paint.Style.STROKE);
        contrast.setColor(0xffffffff);
    }

    void attach(View host) {
        if (host == root) return;
        detach();
        float density = host.getResources().getDisplayMetrics().density;
        preferredStroke = Math.max(2, Math.round(3 * density));
        contrast.setStrokeWidth(Math.max(1, density));
        root = host;
        host.getOverlay().add(this);
    }

    void show(View target) {
        // Both the global visible rectangle and ViewOverlay use root-local coordinates.
        // Adding a screen offset would displace dialogs and popups a second time.
        if (root == null || target == null || !target.isAttachedToWindow()
                || target.getRootView() != root || !target.isShown() || target.getAlpha() <= 0
                || root.getWindowVisibility() != View.VISIBLE || !target.getGlobalVisibleRect(visible)
                || !visible.intersect(0, 0, root.getWidth(), root.getHeight())) {
            hide();
            return;
        }
        if (!visible.equals(getBounds())) setBounds(visible);
    }

    void hide() {
        if (!getBounds().isEmpty()) setBounds(0, 0, 0, 0);
    }

    void detach() {
        if (root == null) return;
        View old = root;
        root = null;
        hide();
        old.getOverlay().remove(this);
    }

    // GradientDrawable insets the fill by half the stroke on each side. Leave at least one pixel.
    static int strokeFor(int preferred, int width, int height) {
        return Math.min(preferred, Math.max(0, Math.min(width, height) - 1));
    }

    @Override protected void onBoundsChange(Rect bounds) {
        super.onBoundsChange(bounds);
        if (bounds.isEmpty()) return;
        int width = strokeFor(preferredStroke, bounds.width(), bounds.height());
        if (width != stroke) {
            stroke = width;
            setStroke(stroke, BLUE);
            setColor(stroke == 0 ? BLUE : 0x480075ed);
        }
        // Drawable.setBounds invalidates only the old bounds. Also redraw the new region on
        // first display, after a move, and when PreviewCapture restores the saved bounds.
        invalidateSelf();
    }

    @Override public void draw(Canvas canvas) {
        Rect bounds = getBounds();
        if (bounds.isEmpty()) return;
        super.draw(canvas);
        // A thin inner keyline keeps a blue border visible against similarly colored content.
        float inset = stroke + contrast.getStrokeWidth() / 2;
        if (bounds.width() > inset * 2 && bounds.height() > inset * 2) {
            canvas.drawRect(bounds.left + inset, bounds.top + inset,
                    bounds.right - inset, bounds.bottom - inset, contrast);
        }
    }
}
