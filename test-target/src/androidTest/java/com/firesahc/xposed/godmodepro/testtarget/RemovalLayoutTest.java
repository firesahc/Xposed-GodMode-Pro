package com.firesahc.xposed.godmodepro.testtarget;

import android.content.Context;
import android.test.InstrumentationTestCase;
import android.view.View;
import android.view.ViewGroup;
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
        var fullRows = new GridLayoutManager(context, 2);
        fullRows.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
            @Override public int getSpanSize(int position) { return 2; }
        });
        verifyRows(context, fullRows);
        verifyColumns(context);
        verifyWeights(context);
    }

    private static void layout(View group) {
        group.measure(View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY));
        group.layout(0, 0, 600, 400);
    }

    private static RecyclerView list(Context context, RecyclerView.LayoutManager manager, int count) {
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
            @Override public void onBindViewHolder(RecyclerView.ViewHolder holder, int position) {}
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
        return list.getChildAt(2).getTop() - list.getChildAt(0).getBottom();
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

    private static void verifyWeights(Context context) {
        var row = new LinearLayout(context);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < 3; i++)
            row.addView(new View(context), new LinearLayout.LayoutParams(0, MATCH_PARENT, 1));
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
}
