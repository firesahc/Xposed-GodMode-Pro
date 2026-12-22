package com.firesahc.xposed.godmodepro.runtime.matching;

import org.junit.Test;

import static com.firesahc.xposed.godmodepro.runtime.matching.ObservationRetry.Decision.*;
import static org.junit.Assert.*;

public class ObservationRetryTest {
    @Test public void partialFramesCannotRenewLease() {
        ObservationRetry retry = new ObservationRetry();
        assertEquals(HOLD_UNTIL_DEADLINE, retry.incomplete(10, true, true));
        assertEquals(210, retry.deadline());
        assertEquals(HOLD_UNTIL_DEADLINE, retry.incomplete(209, true, true));
        assertEquals(210, retry.deadline());
        assertEquals(RELEASE_IF_OWNED, retry.incomplete(210, true, true));
        assertThrows(IllegalStateException.class, retry::deadline);
    }

    @Test public void revokeDetachAndLostOwnershipDoNotWaitForTimeout() {
        ObservationRetry retry = new ObservationRetry();
        retry.incomplete(1, true, true);
        assertEquals(RELEASE_IF_OWNED, retry.incomplete(2, false, true));
        assertThrows(IllegalStateException.class, retry::deadline);
        retry.incomplete(3, true, true);
        assertEquals(FORGET, retry.incomplete(4, false, false));
        assertEquals(FORGET, retry.incomplete(5, true, false));
        retry.incomplete(6, true, true);
        retry.cancel();
        assertThrows(IllegalStateException.class, retry::deadline);
    }
}
