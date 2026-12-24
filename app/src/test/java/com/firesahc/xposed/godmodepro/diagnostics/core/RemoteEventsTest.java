package com.firesahc.xposed.godmodepro.diagnostics.core;

import com.firesahc.xposed.godmodepro.diagnostics.api.*;
import com.firesahc.xposed.godmodepro.ipc.ILogCheckpoint;
import com.firesahc.xposed.godmodepro.ipc.ILogIngress;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.Test;
import static org.junit.Assert.*;

public class RemoteEventsTest {
    private final AtomicLong now = new AtomicLong();
    private final RemoteEvents sender = new RemoteEvents(null, 16, now::get) {
        @Override protected void pump() {}
        @Override protected void wake(long delay) {}
    };
    private final LogPolicy policy = new LogPolicy(7, 11, 2, "", 0);
    private final DiagnosticEvent event = DiagnosticEvent.builder(DiagnosticCodes.Code.MODULE_INIT,
            DiagnosticLevel.INFO, DiagnosticRole.SYSTEM, "instance").build();

    private static class Receiver implements ILogIngress {
        int calls;
        boolean fail;
        @Override public android.os.IBinder asBinder() { return null; }
        @Override public int capabilities() { return 1; }
        @Override public String[] policy() { return null; }
        @Override public void checkpoint(long generation, long version, ILogCheckpoint callback) {}
        @Override public void applied(long generation, long version, int confirmed, int total) {}
        @Override public int offer(long generation, long version, byte[] bytes) {
            calls++;
            if (fail) throw new IllegalStateException();
            return calls == 1 ? LogPolicy.BUSY : LogPolicy.ACCEPTED;
        }
    }

    @Test public void explicitBusyRetriesOnlyWithCapability() throws Exception {
        sender.update(policy);
        var legacy = new Receiver();
        assertEquals(LogPolicy.BUSY, sender.send(legacy, policy, List.of(event)));
        assertEquals(1, legacy.calls);
        sender.atomicIngress = true;
        var receiver = new Receiver();
        assertEquals(LogPolicy.ACCEPTED, sender.send(receiver, policy, List.of(event)));
        assertEquals(2, receiver.calls);
        assertEquals(1, sender.pending(RemoteEvents.Loss.BUSY));
    }

    @Test public void onlyIdenticalHookFailuresAreAggregated() {
        sender.update(policy);
        var failure = DiagnosticEvent.builder(DiagnosticCodes.Code.HOOK_INSTALL, DiagnosticLevel.WARN,
                DiagnosticRole.TARGET, "instance").errorCode("WINDOW_HOOK_FAILED").build();
        sender.tryEmit(failure);
        sender.tryEmit(failure);
        sender.tryEmit(failure.toBuilder().errorCode("LIST_HOOK_UNAVAILABLE").build());
        sender.tryEmit(failure.toBuilder().elapsedNanos(11_000_000_000L).build());
        var batch = sender.local.drain(8);
        assertEquals(3, batch.size());
        assertEquals(Long.valueOf(2), batch.get(2).count());
        DiagnosticCodes.validate(batch.get(2));
    }

    @Test public void unknownReplyIsCountedByEventAndNeverRetried() {
        sender.update(policy);
        sender.atomicIngress = true;
        var receiver = new Receiver();
        receiver.fail = true;
        assertThrows(IllegalStateException.class, () -> sender.send(receiver, policy, List.of(event, event)));
        assertEquals(1, receiver.calls);
        assertEquals(2, sender.pending(RemoteEvents.Loss.UNKNOWN_DELIVERY));
    }

    @Test public void expiredOrRetiredBatchesNeverReachBinder() throws Exception {
        sender.update(policy);
        assertTrue(sender.tryEmit(event));
        var receiver = new Receiver();
        var batch = sender.local.drain(8);
        now.set(300_000);
        assertEquals(LogPolicy.DISABLED, sender.send(receiver, policy, batch));
        assertEquals(1, sender.pending(RemoteEvents.Loss.EXPIRED));
        sender.update(LogPolicy.UNKNOWN);
        assertEquals(LogPolicy.STALE, sender.send(receiver, policy, batch));
        assertEquals(0, receiver.calls);
    }
}
