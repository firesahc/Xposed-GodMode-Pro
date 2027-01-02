package com.firesahc.xposed.godmodepro.diagnostics.core;

import android.os.SystemClock;
import com.firesahc.xposed.godmodepro.diagnostics.api.*;
import com.firesahc.xposed.godmodepro.ipc.ILogIngress;
import java.util.EnumMap;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Supplier;
import java.util.function.LongSupplier;

/** One background sender per producing process. A disconnected producer never touches business IPC. */
public abstract class RemoteEvents implements DiagnosticSink {
    protected final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(
            r -> new Thread(r, "GodModePro-diagnostics"));

    protected volatile boolean atomicIngress;
    protected enum Loss { UNKNOWN_GENERATION, EXPIRED, FULL, EVICTED, TOO_LARGE, BUSY, STALE, INVALID,
        DISABLED, UNKNOWN_DELIVERY, UNAVAILABLE, CHECKPOINT_TIMEOUT, CHECKPOINT_REJECTED,
        CHECKPOINT_UNAVAILABLE, CHECKPOINT_STALE }
    private final AtomicLongArray losses = new AtomicLongArray(Loss.values().length);
    private final EnumMap<Loss, long[]> checkpointTimes = new EnumMap<>(Loss.class);
    private final EventAggregator repeatedErrors = new EventAggregator(128, 10_000_000_000L);

    protected final void lost(Loss reason, int count) {
        losses.getAndUpdate(reason.ordinal(), n -> n > Long.MAX_VALUE - count ? Long.MAX_VALUE : n + count);
    }

    long pending(Loss reason) { return losses.get(reason.ordinal()); }

    // Recorded and reported by the relay worker only. A warning may be emitted much later.
    protected final void checkpointIssue(Loss reason) {
        long now = System.nanoTime();
        checkpointTimes.computeIfAbsent(reason, ignored -> new long[]{now, now})[1] = now;
        lost(reason, 1);
    }

    private BoundedEventBuffer buffer() {
        return new BoundedEventBuffer(capacity, capacity * 512, app == null ? 300000 : 60000,
                clock, n -> lost(Loss.EXPIRED, n), n -> lost(Loss.EVICTED, n));
    }
    private final AtomicBoolean scheduled = new AtomicBoolean();
    private long nextReport;
    private final String app;
    private final int capacity;
    protected volatile LogPolicy policy = LogPolicy.UNKNOWN;
    protected volatile BoundedEventBuffer local;

    private final LongSupplier clock;

    protected RemoteEvents(String app, int capacity) {
        this(app, capacity, SystemClock::elapsedRealtime);
    }

    RemoteEvents(String app, int capacity, LongSupplier clock) {
        this.clock = clock;
        this.app = app;
        this.capacity = capacity;
        local = buffer();
    }

    protected synchronized void update(LogPolicy next) {
        if (policy.equals(next)) return;
        if (app == null && policy.generation() != next.generation()) {
            for (Loss reason : checkpointTimes.keySet()) losses.set(reason.ordinal(), 0);
            checkpointTimes.clear();
        }
        policy = LogPolicy.UNKNOWN;
        synchronized (local) {
            lost(Loss.STALE, local.size());
            local.clear();
            repeatedErrors.clear();
        }
        local = buffer();
        policy = next;
        DiagnosticRuntime.detailUntil(app != null && app.equals(next.target()) ? next.until() : 0);
    }

    protected void wake(long delay) {
        if (scheduled.compareAndSet(false, true)) worker.schedule(() -> {
            scheduled.set(false);
            try { pump(); } catch (Exception | LinkageError unavailable) { /* send accounts for uncertain batches */ }
        }, delay, TimeUnit.MILLISECONDS);
    }

    protected abstract void pump() throws Exception;

    private boolean active(LogPolicy p) {
        if (!p.known()) lost(Loss.UNKNOWN_GENERATION, 1);
        return p.known() && p.mode() != 0;
    }

    @Override public boolean tryEmit(EventSpec spec) {
        var p = policy;
        if (!active(p)) return false;
        if (!p.allows(spec.level(), app == null ? spec.appRef() : app, clock.getAsLong())) return false;
        var event = spec.factory().get();
        return enqueue(event, p);
    }

    @Override public boolean tryEmit(DiagnosticEvent event) {
        var p = policy;
        return active(p) && enqueue(event, p);
    }

    private boolean enqueue(DiagnosticEvent event, LogPolicy p) {
        var buffer = local;
        BoundedEventBuffer.OfferResult result;
        synchronized (buffer) {
            if (p != policy || buffer != local) { lost(Loss.STALE, 1); return false; }
            if (!p.allows(event.level(), app == null ? event.appRef() : app, clock.getAsLong())) return false;
            // Preserve individual grants, commits, snapshot versions and window transitions.
            if (event.code() == DiagnosticCodes.Code.HOOK_INSTALL && event.errorCode() != null) {
                var decision = repeatedErrors.record(event, event.elapsedNanos());
                if (decision.decision() == EventAggregator.Decision.SUPPRESS) return true;
                event = decision.event();
            }
            result = buffer.offer(event);
        }
        if (result == BoundedEventBuffer.OfferResult.DROPPED_INCOMING) lost(Loss.FULL, 1);
        if (result == BoundedEventBuffer.OfferResult.REJECTED_TOO_LARGE) lost(Loss.TOO_LARGE, 1);
        wake(1000);
        return result == BoundedEventBuffer.OfferResult.ACCEPTED || result == BoundedEventBuffer.OfferResult.EVICTED_LOWER_PRIORITY;
    }

    @Override public boolean tryEmit(Supplier<DiagnosticEvent> factory) {
        var p = policy;
        return active(p) && enqueue(factory.get(), p);
    }

    protected final int send(ILogIngress remote, LogPolicy p, List<DiagnosticEvent> events) throws Exception {
        if (events.isEmpty()) return LogPolicy.ACCEPTED;
        int count = events.size();
        long deadline = local.batchDeadline();
        byte[] bytes;
        try { bytes = BatchCodec.encode(events); }
        catch (RuntimeException invalid) { lost(Loss.INVALID, count); return LogPolicy.INVALID; }
        for (int attempt = 0; ; attempt++) {
            if (p != policy || !p.known()) { lost(Loss.STALE, count); return LogPolicy.STALE; }
            long now = clock.getAsLong();
            if (now >= deadline) { lost(Loss.EXPIRED, count); return LogPolicy.DISABLED; }
            for (var event : events) {
                if (!p.allows(event.level(), app == null ? event.appRef() : app, now)) {
                    lost(Loss.DISABLED, count);
                    return LogPolicy.DISABLED;
                }
            }
            int result;
            try { result = remote.offer(p.generation(), p.version(), bytes); }
            catch (Exception | LinkageError failure) {
                lost(Loss.UNKNOWN_DELIVERY, count);
                throw failure;
            }
            if (result == LogPolicy.ACCEPTED) return result;
            if (shouldRetry(result, attempt)) {
                try { Thread.sleep(250); }
                catch (InterruptedException stop) {
                    Thread.currentThread().interrupt();
                    lost(Loss.BUSY, count);
                    throw stop;
                }
                continue;
            }
            lost(switch (result) {
                case LogPolicy.BUSY -> Loss.BUSY;
                case LogPolicy.STALE -> Loss.STALE;
                case LogPolicy.DISABLED -> Loss.DISABLED;
                case LogPolicy.INVALID -> Loss.INVALID;
                default -> Loss.UNKNOWN_DELIVERY;
            }, count);
            return result;
        }
    }

    final boolean shouldRetry(int result, int attempt) {
        return result == LogPolicy.BUSY && attempt == 0 && (app != null || atomicIngress);
    }

    protected void reportDrops(DiagnosticRole role) {
        long now = clock.getAsLong();
        if (now < nextReport || !policy.known() || policy.mode() == 0) return;
        long legacyTotal = 0;
        for (Loss loss : Loss.values()) {
            long count = losses.getAndSet(loss.ordinal(), 0);
            if (count <= 0) continue;
            nextReport = now + 60000;
            if (role == DiagnosticRole.TARGET && !atomicIngress) {
                legacyTotal = legacyTotal > Long.MAX_VALUE - count ? Long.MAX_VALUE : legacyTotal + count;
                continue;
            }
            var interval = checkpointTimes.remove(loss);
            DiagnosticRuntime.emit(DiagnosticCodes.Code.PIPELINE_DROP, DiagnosticLevel.WARN,
                    role, null, b -> {
                        b.count(count).reason(loss.name());
                        if (interval != null) b.firstNs(interval[0]).lastNs(interval[1]);
                    });
        }
        long total = legacyTotal;
        if (total > 0) DiagnosticRuntime.emit(DiagnosticCodes.Code.PIPELINE_DROP, DiagnosticLevel.WARN,
                role, null, b -> b.count(total));
    }
}
