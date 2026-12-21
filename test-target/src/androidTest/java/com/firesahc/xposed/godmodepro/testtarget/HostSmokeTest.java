package com.firesahc.xposed.godmodepro.testtarget;

import android.content.Intent;
import android.os.SystemClock;
import android.test.InstrumentationTestCase;
import android.view.View;
import android.view.WindowManager;
import android.view.inspector.WindowInspector;
import android.widget.TextView;

import java.util.concurrent.atomic.AtomicBoolean;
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
