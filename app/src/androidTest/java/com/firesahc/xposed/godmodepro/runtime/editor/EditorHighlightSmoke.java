package com.firesahc.xposed.godmodepro.runtime.editor;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.view.View;

/** Exercise the real overlay and software capture without opening a window. */
public final class EditorHighlightSmoke {
    private EditorHighlightSmoke() {}

    public static void verify(Context context) {
        var root = new View(context) {
            boolean attached = true;
            @Override public boolean isAttachedToWindow() { return attached; }
            @Override public boolean isShown() { return attached; }
            @Override public int getWindowVisibility() { return VISIBLE; }
        };
        root.layout(0, 0, 60, 40);
        root.setBackgroundColor(Color.WHITE);
        var outline = new EditorHighlight();
        outline.attach(root);
        try {
            var area = new Rect(0, 0, 60, 40);
            outline.show(root, false);
            check(outline.getColor() == 0x96FF0000 && area.equals(outline.getBounds()), "ordinary selection");
            var overlay = outline.getCallback();
            var counter = new Drawable.Callback() {
                int changes;
                @Override public void invalidateDrawable(Drawable who) { changes++; }
                @Override public void scheduleDrawable(Drawable who, Runnable what, long when) {}
                @Override public void unscheduleDrawable(Drawable who, Runnable what) {}
            };
            outline.setCallback(counter);
            outline.show(root, true);
            check(outline.getColor() == 0x96FFC107 && area.equals(outline.getBounds())
                    && counter.changes > 0, "same bounds change color");
            counter.changes = 0;
            outline.show(root, true);
            check(counter.changes == 0, "unchanged frame does not invalidate");
            outline.setCallback(overlay);

            var shot = PreviewCapture.draw(root, root, true, outline);
            check(shot != null, "capture");
            try {
                check(shot.image().getPixel(30, 20) == Color.WHITE, "preview excludes highlight");
                check(area.equals(outline.getBounds()) && outline.getColor() == 0x96FFC107,
                        "capture restores highlight");
            } finally {
                shot.image().recycle();
            }
            outline.hide();
            check(outline.getBounds().isEmpty(), "hidden during preview");
            outline.show(root, true);
            check(area.equals(outline.getBounds()), "visible again");
            outline.show(root, false);
            check(outline.getColor() == 0x96FF0000, "ordinary selection restored");
            root.attached = false;
            outline.show(root, true);
            check(outline.getBounds().isEmpty(), "detached target");
        } finally {
            outline.detach();
        }
        check(outline.getCallback() == null, "removed from overlay");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
