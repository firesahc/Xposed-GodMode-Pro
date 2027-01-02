package com.firesahc.xposed.godmodepro.authority;

import com.firesahc.xposed.godmodepro.diagnostics.core.LogPolicy;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;
import static org.junit.Assert.*;

public class DiagnosticRelayTest {
    private final DiagnosticRelay.Checkpoints checkpoints = new DiagnosticRelay.Checkpoints();
    private final LogPolicy policy = new LogPolicy(7, 11, 2, "", 0);

    @Test public void idleConnectionIsRetiredOnlyForMissingReplyOrUnavailablePeer() {
        checkpoints.accepted(policy);
        assertFalse(DiagnosticRelay.Checkpoints.reusable(checkpoints.settle(policy, (p, r) -> {}, 0)));
        checkpoints.accepted(policy);
        assertFalse(DiagnosticRelay.Checkpoints.reusable(checkpoints.settle(policy,
                (p, r) -> { throw new IllegalStateException(); }, 0)));
        for (boolean synced : new boolean[]{true, false}) {
            checkpoints.accepted(policy);
            assertTrue(DiagnosticRelay.Checkpoints.reusable(checkpoints.settle(policy,
                    (p, r) -> r.complete(synced), 0)));
        }
        assertTrue(DiagnosticRelay.Checkpoints.reusable(checkpoints.settle(policy, null, 0)));
    }

    @Test public void acceptedBatchesShareOneBarrierAndDisconnectDoesNotRepeatIt() {
        var calls = new AtomicInteger();
        DiagnosticRelay.Checkpoints.Request request = (expected, reply) -> {
            assertSame(policy, expected);
            calls.incrementAndGet();
            reply.complete(true);
        };
        for (int i = 0; i < 100; i++) checkpoints.accepted(policy);
        assertNull(checkpoints.settle(policy, request, 0));
        assertNull(checkpoints.settle(policy, request, 0));
        assertEquals(1, calls.get());
    }

    @Test public void lateReplyCannotConfirmSubsequentAcceptedData() {
        var late = new AtomicReference<CompletableFuture<Boolean>>();
        checkpoints.accepted(policy);
        assertEquals("CHECKPOINT_TIMEOUT", String.valueOf(checkpoints.settle(policy,
                (expected, reply) -> late.set(reply), 0)));
        assertNull(checkpoints.settle(policy, null, 0));
        checkpoints.accepted(policy);
        assertEquals("CHECKPOINT_REJECTED", String.valueOf(checkpoints.settle(policy, (expected, reply) -> {
            late.get().complete(true);
            reply.complete(false);
        }, 0)));
    }

    @Test public void staleAndUnavailableCheckpointsAreNotReplayed() {
        for (var next : new LogPolicy[]{new LogPolicy(8, 11, 2, "", 0), new LogPolicy(7, 12, 2, "", 0)}) {
            checkpoints.accepted(policy);
            assertEquals("CHECKPOINT_STALE", String.valueOf(checkpoints.settle(next,
                    (expected, reply) -> fail("retired policy sent"), 0)));
            assertNull(checkpoints.settle(next, null, 0));
        }
        checkpoints.accepted(policy);
        assertEquals("CHECKPOINT_UNAVAILABLE", String.valueOf(checkpoints.settle(policy, null, 0)));
        checkpoints.accepted(policy);
        assertEquals("CHECKPOINT_UNAVAILABLE", String.valueOf(checkpoints.settle(policy,
                (expected, reply) -> { throw new IllegalStateException(); }, 0)));
        assertNull(checkpoints.settle(policy, null, 0));
    }
}
