package com.firesahc.xposed.godmodepro.authority;

import org.junit.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

public class GrantSlotTest {
    private final GrantSlot<String> grants = new GrantSlot<>();

    @Test public void pendingRequestCannotReplaceAnEstablishedGrant() throws Exception {
        race(false);
    }

    @Test public void checkingOnlyVacancyWouldAcceptAnObsoleteRequestAfterRelease() throws Exception {
        race(true);
    }

    private void race(boolean release) throws Exception {
        var waiting = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        var old = new FutureTask<>(() -> {
            long expected;
            synchronized (grants) { expected = grants.revision(); }
            waiting.countDown();
            assertTrue(resume.await(5, TimeUnit.SECONDS));
            synchronized (grants) {
                // Vacancy alone cannot distinguish empty -> occupied -> empty.
                assertEquals(release, grants.current() == null);
                assertThrows(IllegalStateException.class, () -> grants.replace(expected, "old"));
            }
            return null;
        });
        new Thread(old).start();
        try {
            assertTrue(waiting.await(5, TimeUnit.SECONDS));
            synchronized (grants) {
                assertNull(grants.replace(grants.revision(), "new"));
                if (release) assertEquals("new", grants.clear());
            }
        } finally {
            resume.countDown();
        }
        old.get(5, TimeUnit.SECONDS);
        assertEquals(release ? null : "new", grants.current());
    }

    @Test public void replacementRequiresFreshObservationAndInvalidationExpiresEmptySlot() {
        long empty = grants.revision();
        assertNull(grants.clear());
        assertThrows(IllegalStateException.class, () -> grants.replace(empty, "lost"));
        long first = grants.revision();
        grants.replace(first, "one");
        assertThrows(IllegalStateException.class, () -> grants.replace(first, "two"));
        assertEquals("one", grants.replace(grants.revision(), "two"));
        assertEquals("two", grants.current());
    }
}
