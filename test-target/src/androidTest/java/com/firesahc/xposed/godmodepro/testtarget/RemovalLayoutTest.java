package com.firesahc.xposed.godmodepro.testtarget;

import android.content.Context;
import android.test.InstrumentationTestCase;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

/** Layout controls without injection. Observe visible siblings, not the hidden view's cached bounds. */
@SuppressWarnings("deprecation")
public final class RemovalLayoutTest extends InstrumentationTestCase {
    public void testRemovalLayouts() throws Throwable {
        runTestOnUiThread(() -> verify(getInstrumentation().getTargetContext()));
    }

    static void verify(Context context) {
        verifyRows(context, new LinearLayoutManager(context));
        var early = list(context, new LinearLayoutManager(context), 3, true);
        assertEquals("collapsed on first bind", 0, currentGap(early));
        var fullRows = new GridLayoutManager(context, 2);
        fullRows.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
            @Override public int getSpanSize(int position) { return 2; }
        });
        verifyRows(context, fullRows);
        verifyRebind(context, new LinearLayoutManager(context), 989);
        var fullSpan = new GridLayoutManager(context, 2);
        fullSpan.setSpanSizeLookup(fullRows.getSpanSizeLookup());
        verifyRebind(context, fullSpan, 398);
        verifyColumns(context);
        verifyWeights(context);
        verifyHostWrites(context, false);
        verifyHostWrites(context, true);
    }

    private static void layout(View group) {
        layout(group, 400);
    }

    private static void layout(View group, int height) {
        group.measure(View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        group.layout(0, 0, 600, height);
    }

    private static RecyclerView list(Context context, RecyclerView.LayoutManager manager, int count) {
        return list(context, manager, count, false);
    }

    private static RecyclerView list(Context context, RecyclerView.LayoutManager manager, int count,
                                     boolean collapseMiddle) {
        var list = new RecyclerView(context);
        list.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        list.setItemAnimator(null);
        list.setLayoutManager(manager);
        list.setAdapter(new RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            @Override public int getItemCount() { return count; }
            @Override public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int type) {
                var item = new LinearLayout(context);
                item.setLayoutParams(manager.generateDefaultLayoutParams());
                size(item, MATCH_PARENT, WRAP_CONTENT);
                item.addView(new View(context), MATCH_PARENT, 100);
                return new RecyclerView.ViewHolder(item) {};
            }
            @Override public void onBindViewHolder(RecyclerView.ViewHolder holder, int position) {
                if (collapseMiddle && position == 1) {
                    holder.itemView.setVisibility(View.GONE);
                    size(holder.itemView, 0, 0);
                }
            }
        });
        layout(list);
        assertEquals(count, list.getChildCount());
        return list;
    }

    private static void size(View item, int width, int height) {
        var params = item.getLayoutParams();
        params.width = width;
        params.height = height;
        item.setLayoutParams(params);
    }

    private static void verifyRows(Context context, RecyclerView.LayoutManager manager) {
        var list = list(context, manager, 3);
        var middle = list.getChildAt(1);
        assertEquals(100, gap(list));
        middle.setVisibility(View.GONE);
        assertEquals("GONE alone retains a row", 100, gap(list));
        size(middle, MATCH_PARENT, 0);
        assertEquals("before remeasure", 100, currentGap(list));
        assertEquals("zero height", 0, gap(list));
        size(middle, 0, 0);
        assertEquals("zero width and height", 0, gap(list));
        size(middle, MATCH_PARENT, WRAP_CONTENT);
        middle.setVisibility(View.INVISIBLE);
        assertEquals("invisible keeps space", 100, gap(list));
        middle.setVisibility(View.VISIBLE);
        assertEquals("restored", 100, gap(list));
    }

    private static int gap(RecyclerView list) {
        layout(list);
        return currentGap(list);
    }

    private static int currentGap(RecyclerView list) {
        return list.getChildAt(2).getTop() - list.getChildAt(0).getBottom();
    }

    // Real RecyclerView rebinds, simulated release and recheck. No hooks or rule evaluation here.
    private static void verifyRebind(Context context, RecyclerView.LayoutManager manager, int adHeight) {
        var list = new RecyclerView(context);
        list.setLayoutManager(manager);
        list.setItemAnimator(null);
        class Rows extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
            int middleBinds;
            int contentHeight = adHeight;
            boolean collapse = true;

            @Override public int getItemCount() { return 3; }
            @Override public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int type) {
                var item = new FrameLayout(context);
                item.setLayoutParams(manager.generateDefaultLayoutParams());
                item.addView(new View(context), MATCH_PARENT, 100);
                return new RecyclerView.ViewHolder(item) {};
            }
            @Override public void onBindViewHolder(RecyclerView.ViewHolder holder, int position) {
                if (position != 1) return;
                middleBinds++;
                var item = (FrameLayout) holder.itemView;
                item.setVisibility(View.VISIBLE);
                size(item, MATCH_PARENT, WRAP_CONTENT);
                size(item.getChildAt(0), MATCH_PARENT, contentHeight);
                if (collapse) {
                    item.setVisibility(View.GONE);
                    size(item, 0, 0);
                }
            }
        }
        var rows = new Rows();
        list.setAdapter(rows);
        int viewport = adHeight + 300; // Keep both neighbors in the tree even with the full gap.
        layout(list, viewport);
        var middle = list.getChildAt(1);
        assertEquals(0, currentGap(list));

        int before = rows.middleBinds;
        rows.notifyItemChanged(1);
        layout(list, viewport);
        assertTrue("attached row rebound", rows.middleBinds > before);
        assertSame(middle, list.getChildAt(1));
        assertEquals(0, middle.getMeasuredHeight());
        assertEquals("rechecked before measure", 0, currentGap(list));

        rows.collapse = false;
        rows.notifyItemChanged(1);
        layout(list, viewport);
        middle.setVisibility(View.INVISIBLE);
        assertEquals("late hide leaves full content height", adHeight, currentGap(list));

        rows.collapse = true;
        rows.notifyItemChanged(1);
        layout(list, viewport);
        assertEquals(0, currentGap(list));
        rows.collapse = false;
        rows.contentHeight = 100;
        rows.notifyItemChanged(1);
        layout(list, viewport);
        assertSame(middle, list.getChildAt(1));
        assertEquals(View.VISIBLE, middle.getVisibility());
        assertEquals(list.getWidth(), middle.getWidth());
        assertEquals("ordinary replacement", 100, currentGap(list));
    }

    private static void verifyColumns(Context context) {
        var list = list(context, new GridLayoutManager(context, 5), 5);
        for (int i = 2; i < 4; i++) list.getChildAt(i).setVisibility(View.GONE);
        layout(list);
        assertEquals(480, list.getChildAt(4).getLeft());
        for (int i = 2; i < 4; i++) size(list.getChildAt(i), 0, 0);
        layout(list);
        assertEquals("last item retains its span", 480, list.getChildAt(4).getLeft());
    }

    private static LinearLayout weightedRow(Context context) {
        var row = new LinearLayout(context);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < 3; i++)
            row.addView(new View(context), new LinearLayout.LayoutParams(0, MATCH_PARENT, 1));
        return row;
    }

    private static void verifyWeights(Context context) {
        var row = weightedRow(context);
        layout(row);
        assertEquals(200, row.getChildAt(1).getWidth());
        var last = row.getChildAt(2);
        last.setVisibility(View.GONE);
        layout(row);
        assertEquals(300, row.getChildAt(1).getWidth());
        size(last, 0, 0);
        layout(row);
        assertEquals(300, row.getChildAt(1).getWidth());
        assertEquals(600, row.getChildAt(1).getRight());
    }

    // Model one synchronous correction after a host write, before the first measure.
    private static void verifyHostWrites(Context context, boolean repeated) {
        var row = weightedRow(context);
        var frame = new FrameLayout(context);
        frame.addView(new View(context), MATCH_PARENT, 44);
        frame.addView(new View(context), MATCH_PARENT, 88);
        collapse(row, frame);
        hostShow(row, frame);
        collapse(row, frame);
        if (repeated) hostShow(row, frame);
        measureContainers(row, frame);
        assertGeometry(row, frame, repeated ? 200 : 300, repeated ? 88 : 44);

        if (repeated) {
            collapse(row, frame);
            // Late writes cannot change the sibling and parent bounds already laid out.
            assertGeometry(row, frame, 200, 88);
            measureContainers(row, frame);
            assertGeometry(row, frame, 300, 44);
        }
        hostShow(row, frame);
        measureContainers(row, frame);
        assertGeometry(row, frame, 200, 88);
    }

    private static void collapse(LinearLayout row, FrameLayout frame) {
        for (View target : new View[] { row.getChildAt(2), frame.getChildAt(1) }) {
            target.setVisibility(View.GONE);
            size(target, 0, 0);
        }
    }

    private static void hostShow(LinearLayout row, FrameLayout frame) {
        size(row.getChildAt(2), 0, MATCH_PARENT);
        size(frame.getChildAt(1), MATCH_PARENT, 88);
        row.getChildAt(2).setVisibility(View.VISIBLE);
        frame.getChildAt(1).setVisibility(View.VISIBLE);
    }

    private static void measureContainers(LinearLayout row, FrameLayout frame) {
        layout(row);
        frame.measure(View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.AT_MOST));
        frame.layout(0, 0, 600, frame.getMeasuredHeight());
    }

    private static void assertGeometry(LinearLayout row, FrameLayout frame, int width, int height) {
        assertEquals(width, row.getChildAt(0).getWidth());
        assertEquals(width, row.getChildAt(1).getWidth());
        assertEquals(2 * width, row.getChildAt(1).getRight());
        assertEquals(height, frame.getHeight());
    }
}
