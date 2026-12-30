package com.firesahc.xposed.godmodepro.testtarget;

import android.content.Intent;
import android.os.SystemClock;
import android.test.InstrumentationTestCase;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import java.util.concurrent.atomic.AtomicBoolean;

/** Independent fixture check with injection disabled. Does not assert module behavior. */
@SuppressWarnings("deprecation")
public final class DescendantHostTest extends InstrumentationTestCase {
    public void testPlainCardsChangeContentsInPlace() throws Throwable {
        MainActivity activity = launchActivityWithIntent(getInstrumentation().getTargetContext().getPackageName(),
                MainActivity.class, new Intent(Intent.ACTION_MAIN).addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        assertNotNull(activity);
        try {
            runTestOnUiThread(() -> {
                ViewGroup cards = activity.findViewById(R.id.plain_cards);
                assertEquals(3, cards.getChildCount());
                View original = cards.getChildAt(1);
                for (int i = 0; i < 3; i++) {
                    assertEquals(View.NO_ID, cards.getChildAt(i).getId());
                    assertEquals(original.getClass(), cards.getChildAt(i).getClass());
                }
                assertAds(activity, 0, 1, 0);
                activity.findViewById(R.id.move_ad).performClick();
                assertSame(original, cards.getChildAt(1));
                assertAds(activity, 0, 0, 1);
                activity.findViewById(R.id.repeat_badge).performClick();
                assertAds(activity, 0, 0, 2);
                activity.findViewById(R.id.repeat_ad).performClick();
                assertAds(activity, 2, 0, 2);
                activity.findViewById(R.id.delay_ad).performClick();
                assertAds(activity, 0, 0, 0);
            });
            long deadline = SystemClock.uptimeMillis() + 5000;
            AtomicBoolean restored = new AtomicBoolean();
            do {
                runTestOnUiThread(() -> restored.set(activity.findViewById(R.id.delay_ad).isEnabled()));
                if (restored.get()) break;
                SystemClock.sleep(50);
            } while (SystemClock.uptimeMillis() < deadline);
            assertTrue("Labels never returned", restored.get());
            runTestOnUiThread(() -> assertAds(activity, 2, 0, 2));
        } finally {
            runTestOnUiThread(activity::finish);
        }
    }

    private static void assertAds(MainActivity activity, int... expected) {
        ViewGroup cards = activity.findViewById(R.id.plain_cards);
        for (int i = 0; i < expected.length; i++) {
            ViewGroup badges = cards.getChildAt(i).findViewById(R.id.badges);
            int ads = 0;
            for (int j = 0; j < badges.getChildCount(); j++) {
                TextView badge = (TextView) badges.getChildAt(j);
                if (badge.getVisibility() == View.VISIBLE
                        && activity.getString(R.string.ad_tag).contentEquals(badge.getText())) ads++;
            }
            assertEquals("Card " + i, expected[i], ads);
        }
    }
}
