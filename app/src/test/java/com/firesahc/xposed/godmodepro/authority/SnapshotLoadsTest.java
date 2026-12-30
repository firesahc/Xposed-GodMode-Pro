package com.firesahc.xposed.godmodepro.authority;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.*;

public class SnapshotLoadsTest {
    private final SnapshotLoads<List<String>> loads = new SnapshotLoads<>();

    @Test public void concurrentRegistrationsShareTheLoadIncludingItsRetries() {
        var first = loads.initial("a");
        var other = loads.initial("b");
        assertNull(loads.initial("a"));
        assertNull(loads.get("a"));
        assertTrue(loads.current(first));
        loads.publish("a", List.of());
        assertFalse(loads.current(first));
        assertTrue(loads.current(other));
        assertEquals(List.of(), loads.get("a"));
        assertNull(loads.initial("a"));
    }

    @Test public void disconnectAndInvalidationRejectOldResultsEvenWithoutACachedSnapshot() {
        var first = loads.initial("a");
        loads.remove("a");
        var reconnect = loads.initial("a");
        assertFalse(loads.current(first));
        assertTrue(loads.current(reconnect));
        loads.publish("b", List.of("old"));
        var refresh = loads.refresh("b");
        loads.clear();
        assertNull(loads.get("b"));
        var next = loads.initial("a");
        assertFalse(loads.current(reconnect));
        assertFalse(loads.current(refresh));
        assertTrue(loads.current(next));
    }

    @Test public void explicitRefreshSupersedesPendingReadsAndRetainsValidatedRulesUntilCommit() {
        var first = loads.initial("a");
        var refresh = loads.refresh("a");
        assertFalse(loads.current(first));
        assertTrue(loads.current(refresh));
        loads.publish("a", List.of("previous"));
        var failedRefresh = loads.refresh("a");
        var retry = loads.refresh("a");
        assertFalse(loads.current(failedRefresh));
        assertTrue(loads.current(retry));
        assertEquals(List.of("previous"), loads.get("a"));
        loads.publish("a", List.of("committed"));
        assertFalse(loads.current(retry));
        assertEquals(List.of("committed"), loads.get("a"));
    }
}
