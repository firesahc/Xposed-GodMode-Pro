package com.firesahc.xposed.godmodepro.preview;

/** Fractional edges in the saved bitmap, independent of screen or WebP scaling. */
public record PreviewRegion(Kind kind, float left, float top, float right, float bottom) {
    public enum Kind { TARGET, CONTEXT, WINDOW }
    public static final PreviewRegion TARGET = new PreviewRegion(Kind.TARGET, 0, 0, 1, 1);
    public static final PreviewRegion WINDOW = new PreviewRegion(Kind.WINDOW, 0, 0, 1, 1);

    public PreviewRegion {
        if (kind == null || !(0 <= left && left < right && right <= 1
                && 0 <= top && top < bottom && bottom <= 1))
            throw new IllegalArgumentException("Invalid preview rectangle");
        if (kind != Kind.CONTEXT && (left != 0 || top != 0 || right != 1 || bottom != 1))
            throw new IllegalArgumentException("Only a context image has a subregion");
    }
}
