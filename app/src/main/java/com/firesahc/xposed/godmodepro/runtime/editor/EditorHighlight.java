package com.firesahc.xposed.godmodepro.runtime.editor;

import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.view.View;

/** One non-interactive drawable in the selected window, never a sibling window or a touch layer. */
final class EditorHighlight extends ColorDrawable {
    private static final int NORMAL_COLOR = 0x96FF0000;
    private static final int FEED_COLOR = 0x96FFC107;
    private final Rect visible = new Rect();
    private View root;

    EditorHighlight() {
        super(NORMAL_COLOR);
    }

    void attach(View host) {
        if (host == root) return;
        detach();
        root = host;
        host.getOverlay().add(this);
    }

    void show(View target, boolean feedAvailable) {
        // Both the global visible rectangle and ViewOverlay use root-local coordinates.
        // Adding a screen offset would displace dialogs and popups a second time.
        if (root == null || target == null || !target.isAttachedToWindow()
                || target.getRootView() != root || !target.isShown() || target.getAlpha() <= 0
                || root.getWindowVisibility() != View.VISIBLE || !target.getGlobalVisibleRect(visible)
                || !visible.intersect(0, 0, root.getWidth(), root.getHeight())) {
            hide();
            return;
        }
        // A card and its child can occupy exactly the same rectangle.
        int color = feedAvailable ? FEED_COLOR : NORMAL_COLOR;
        if (getColor() != color) setColor(color);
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

    @Override protected void onBoundsChange(Rect bounds) {
        super.onBoundsChange(bounds);
        // setBounds invalidates the old area only. Refresh the new area even on a static window.
        if (!bounds.isEmpty()) invalidateSelf();
    }
}
