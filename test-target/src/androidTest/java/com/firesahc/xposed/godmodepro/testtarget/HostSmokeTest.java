package com.firesahc.xposed.godmodepro.testtarget;

import android.content.Intent;
import android.os.SystemClock;
import android.test.InstrumentationTestCase;
import android.view.View;
import android.view.WindowManager;
import android.view.inspector.WindowInspector;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

/** Exercise the independent host with injection disabled and no stored module rules. */
@SuppressWarnings("deprecation")
public final class HostSmokeTest extends InstrumentationTestCase {
    public void testIndependentWindows() throws Throwable {
        MainActivity activity = launchActivityWithIntent(
                getInstrumentation().getTargetContext().getPackageName(),
                MainActivity.class, new Intent(Intent.ACTION_MAIN).addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        assertNotNull(activity);
        try {
            await("Host never gained focus", activity::hasWindowFocus);
            runTestOnUiThread(() -> {
                activity.findViewById(R.id.delay).performClick();
                activity.findViewById(R.id.popup_update).performClick();
                View popup = windowWith(R.id.add_dialog);
                assertNotNull(popup);
                WindowManager.LayoutParams params = (WindowManager.LayoutParams) popup.getLayoutParams();
                assertTrue((params.flags & WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) != 0);
                assertText(popup, R.id.sample_title, activity.getString(R.string.loading));
            });
            await("Popup title was not updated", () -> {
                View popup = windowWith(R.id.add_dialog);
                return popup != null && activity.getString(R.string.update)
                        .contentEquals(popup.<TextView>findViewById(R.id.sample_title).getText());
            });
            runTestOnUiThread(() -> {
                activity.findViewById(R.id.delay).performClick();
                windowWith(R.id.add_dialog).findViewById(R.id.add_dialog).performClick();
            });
            await("Expected both popup and dialog", () ->
                    windowWith(R.id.add_dialog) != null && windowWith(android.R.id.button1) != null);
            runTestOnUiThread(() -> windowWith(android.R.id.button1)
                    .findViewById(android.R.id.button1).performClick());
            await("Dialog was not dismissed", () -> windowWith(android.R.id.button1) == null);
            runTestOnUiThread(() -> windowWith(R.id.close).findViewById(R.id.close).performClick());
            await("Popup was not dismissed", () -> windowWith(R.id.close) == null);
            runTestOnUiThread(() -> {
                assertText(activity.getWindow().getDecorView(), R.id.summary,
                        activity.getString(R.string.summary, 2, 2));
                activity.findViewById(R.id.sample_right).performClick();
                assertText(activity.getWindow().getDecorView(), R.id.clicks,
                        activity.getString(R.string.clicks, 0, 1));
            });
        } finally {
            runTestOnUiThread(activity::finish);
        }
    }

    public void testIndependentLists() throws Throwable {
        runTestOnUiThread(() -> RemovalLayoutTest.verify(getInstrumentation().getTargetContext()));
        ListLabActivity activity = launchActivityWithIntent(
                getInstrumentation().getTargetContext().getPackageName(),
                ListLabActivity.class, new Intent(Intent.ACTION_MAIN).addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        assertNotNull(activity);
        try {
            await("List host never gained focus", activity::hasWindowFocus);
            AtomicReference<ListLabActivity.Card> first = new AtomicReference<>();
            await("Expected five mounted rows", () -> {
                RecyclerView list = activity.findViewById(R.id.primary_feed);
                ListLabActivity.Card last = card(list, 4);
                return last != null && last.firstFrame > 0;
            });
            runTestOnUiThread(() -> {
                RecyclerView list = activity.findViewById(R.id.primary_feed);
                RecyclerView other = activity.findViewById(R.id.control_feed);
                RecyclerView nested = activity.findViewById(R.id.nested_feed);
                assertNotNull(card(other, 0));
                assertNotNull(card(nested, 0));
                assertEquals(0, card(list, 0).getItemViewType());
                assertEquals(1, card(list, 1).getItemViewType());
                assertEquals(0, card(list, 3).getItemViewType());
                assertEquals(1, card(list, 0).firstBadgeMask);
                assertEquals(1, card(list, 1).firstBadgeMask);
                assertEquals(3, card(list, 2).firstBadgeMask);
                assertText(card(list, 3).itemView, R.id.badge, activity.getString(R.string.normal_tag));
                first.set(card(list, 0));
            });
            ListLabActivity.Card holder = first.get();
            for (int label : new int[]{R.string.normal_tag, R.string.ad_tag}) {
                int previous = holder.binding;
                runTestOnUiThread(() -> activity.findViewById(R.id.swap_item).performClick());
                await("No first draw for changed binding", () -> holder.binding != previous && holder.firstFrame > 0);
                runTestOnUiThread(() -> {
                    assertSame(holder, card(activity.findViewById(R.id.primary_feed), 0));
                    assertEquals(View.VISIBLE, holder.firstVisibility);
                    assertEquals(1, holder.firstBadgeMask);
                    assertText(holder.itemView, R.id.badge, activity.getString(label));
                });
            }
            runTestOnUiThread(() -> {
                activity.findViewById(R.id.host_hide).performClick();
                assertEquals(View.GONE, holder.itemView.getVisibility());
                activity.findViewById(R.id.host_invisible).performClick();
                assertEquals(View.INVISIBLE, holder.itemView.getVisibility());
                activity.findViewById(R.id.host_show).performClick();
                assertEquals(View.VISIBLE, holder.itemView.getVisibility());
                activity.findViewById(R.id.same_id).performClick();
                assertNull(activity.findViewById(R.id.control_feed));
                activity.findViewById(R.id.same_id).performClick();
                assertNotNull(activity.findViewById(R.id.control_feed));
                activity.findViewById(R.id.add_item).performClick();
            });
            await("Insertion did not shift first row", () -> card(activity.findViewById(R.id.primary_feed), 1) == holder);
            runTestOnUiThread(() -> activity.findViewById(R.id.add_item).performClick());
            await("Removal did not restore first row", () -> card(activity.findViewById(R.id.primary_feed), 0) == holder);
            runTestOnUiThread(() -> activity.findViewById(R.id.jump_feed).performClick());
            await("Last row was never mounted", () -> card(activity.findViewById(R.id.primary_feed), 79) != null);
            await("Did not return to start", () -> card(activity.findViewById(R.id.primary_feed), 0) != null);
        } finally {
            runTestOnUiThread(activity::finish);
        }
    }

    private static ListLabActivity.Card card(RecyclerView list, int position) {
        return (ListLabActivity.Card) list.findViewHolderForAdapterPosition(position);
    }

    private static View windowWith(int viewId) {
        for (View root : WindowInspector.getGlobalWindowViews()) {
            if (root.findViewById(viewId) != null) return root;
        }
        return null;
    }

    private static void assertText(View root, int id, String value) {
        assertEquals(value, root.<TextView>findViewById(id).getText().toString());
    }

    private void await(String failure, BooleanSupplier condition) throws Throwable {
        long end = SystemClock.uptimeMillis() + 5000;
        AtomicBoolean satisfied = new AtomicBoolean();
        do {
            runTestOnUiThread(() -> satisfied.set(condition.getAsBoolean()));
            if (satisfied.get()) return;
            SystemClock.sleep(30);
        } while (SystemClock.uptimeMillis() < end);
        fail(failure);
    }
}
