package com.firesahc.xposed.godmodepro.manager.overlay;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.ScrollView;

/** Limit only the scrolling content. The weighted parent reserves the header and actions first. */
public final class EditorScrollView extends ScrollView {
    private int pendingScroll = -1;

    public EditorScrollView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    // The body may be folded while a remote page change is in flight. Wait for its new size.
    void restoreScroll(int y) {
        pendingScroll = y;
        requestLayout();
    }

    int savedScroll() { return pendingScroll >= 0 ? pendingScroll : getScrollY(); }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        if (pendingScroll >= 0) {
            scrollTo(0, pendingScroll);
            pendingScroll = -1;
        }
    }

    @Override protected void onMeasure(int width, int height) {
        int limit = Math.round(288 * getResources().getDisplayMetrics().density);
        if (MeasureSpec.getMode(height) == MeasureSpec.AT_MOST && MeasureSpec.getSize(height) > limit)
            height = MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST);
        super.onMeasure(width, height);
    }
}
