package com.firesahc.xposed.godmodepro.diagnostics.core;

import android.os.SystemClock;
import com.firesahc.xposed.godmodepro.diagnostics.api.*;
import com.firesahc.xposed.godmodepro.ipc.ILogIngress;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Supplier;

/** One background sender per producing process. A disconnected producer never touches business IPC. */
public abstract class RemoteEvents implements DiagnosticSink {
    protected final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(
            r -> new Thread(r, "GodModePro-diagnostics"));
    protected final AtomicLong dropped = new AtomicLong();
    private final AtomicBoolean scheduled = new AtomicBoolean();
    private long nextReport;
    private final String app;
    private final int capacity;
    protected volatile LogPolicy policy = LogPolicy.UNKNOWN;
    protected volatile BoundedEventBuffer local;

    protected RemoteEvents(String app, int capacity) {
        this.app = app;
        this.capacity = capacity;
        local = new BoundedEventBuffer(capacity, capacity * 512);
    }

    protected synchronized void update(LogPolicy next) {
        if (policy.equals(next)) return;
        policy = LogPolicy.UNKNOWN;
        local = new BoundedEventBuffer(capacity, capacity * 512);
        policy = next;
        DiagnosticRuntime.detailUntil(app != null && app.equals(next.target()) ? next.until() : 0);
    }

    protected void wake(long delay) {
        if (scheduled.compareAndSet(false, true)) worker.schedule(() -> {
            scheduled.set(false);
            try { pump(); } catch (Exception | LinkageError unavailable) { dropped.incrementAndGet(); }
        }, delay, TimeUnit.MILLISECONDS);
    }

    protected abstract void pump() throws Exception;

    @Override public boolean tryEmit(EventSpec spec) {
        var p = policy;
        if (!p.allows(spec.level(), app == null ? spec.appRef() : app, SystemClock.elapsedRealtime())) return false;
        var event = spec.factory().get();
        return enqueue(event, p);
    }

    @Override public boolean tryEmit(DiagnosticEvent event) {
        return enqueue(event, policy);
    }

    private boolean enqueue(DiagnosticEvent event, LogPolicy p) {
        var buffer = local;
        if (!p.allows(event.level(), app == null ? event.appRef() : app, SystemClock.elapsedRealtime()) || p != policy) return false;
        var result = buffer.offer(event);
        if (result != BoundedEventBuffer.OfferResult.ACCEPTED) dropped.incrementAndGet();
        wake(1000);
        return result == BoundedEventBuffer.OfferResult.ACCEPTED || result == BoundedEventBuffer.OfferResult.EVICTED_LOWER_PRIORITY;
    }

    @Override public boolean tryEmit(Supplier<DiagnosticEvent> factory) { return tryEmit(factory.get()); }
    @Override public boolean tryEmitImmediate(CrashSpec crash) { return false; }

    protected final int send(ILogIngress remote, LogPolicy p, List<DiagnosticEvent> events) throws Exception {
        if (events.isEmpty()) return LogPolicy.ACCEPTED;
        byte[] bytes = BatchCodec.encode(events);
        int result = remote.offer(p.generation(), p.version(), bytes);
        if (result != LogPolicy.ACCEPTED) dropped.addAndGet(events.size());
        return result;
    }

    protected void reportDrops(DiagnosticRole role) {
        long now = SystemClock.elapsedRealtime();
        if (now < nextReport || dropped.get() == 0) return;
        nextReport = now + 60000;
        long count = dropped.getAndSet(0);
        if (count > 0) DiagnosticRuntime.emit(DiagnosticCodes.Code.PIPELINE_DROP, DiagnosticLevel.WARN,
                role, null, b -> b.count(count));
    }
}
