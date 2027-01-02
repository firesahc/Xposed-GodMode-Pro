package com.firesahc.xposed.godmodepro.diagnostics.store;

import android.os.SystemClock;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticEvent;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticSink;
import com.firesahc.xposed.godmodepro.diagnostics.core.LogPolicy;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.LongSupplier;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Only the manager has the per-generation pseudonym key. */
public final class LogDiagnosticSink implements DiagnosticSink, AutoCloseable {
    private final LogWriter writer;
    private final Path root;
    private volatile SecretKeySpec key;
    volatile LogPolicy policy = LogPolicy.UNKNOWN;
    final AtomicLong lost = new AtomicLong();
    private final AdmissionQueue queue = new AdmissionQueue();
    private final Thread prepare;
    private final LongSupplier clock;
    private boolean closed;
    private Checkpoint barrier;
    private long accountedLosses;
    private String lastCheckpoint = "none";
    private String lastRejection;
    private long rejections;

    private record Checkpoint(LogPolicy policy, long[] prefix, CompletableFuture<Boolean> result) {}

    LogDiagnosticSink(Path root) throws IOException {
        this(root, SystemClock::elapsedRealtime);
    }

    LogDiagnosticSink(Path root, LongSupplier clock) throws IOException {
        this.root = root;
        this.clock = clock;
        writer = new LogWriter(root, LogWriterConfig.builder().build());
        prepare = new Thread(this::consume, "GodModePro-redact");
        try {
            rotateKey();
            prepare.start();
        } catch (IOException | RuntimeException failure) {
            writer.close();
            throw failure;
        }
    }

    void rotateKey() throws IOException {
        Path path = root.resolve("alias-" + writer.generation());
        try (var keys = Files.newDirectoryStream(root, "alias-*")) {
            for (Path old : keys) if (!old.equals(path)) Files.deleteIfExists(old);
        }
        if (!Files.exists(path) || Files.size(path) != 32) {
            byte[] bytes = new byte[32];
            new SecureRandom().nextBytes(bytes);
            Files.write(path, bytes);
        }
        key = new SecretKeySpec(Files.readAllBytes(path), "HmacSHA256");
    }

    private String alias(String domain, String raw) throws GeneralSecurityException {
        if (raw == null) return null;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(key);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(
                mac.doFinal((domain + ":" + raw).getBytes(StandardCharsets.UTF_8))).substring(0, 16);
    }

    synchronized void update(LogPolicy next) {
        policy = next;
        if (next.mode() == 0) writer.discardWaiting();
        notifyAll();
    }

    synchronized int offer(List<DiagnosticEvent> batch, LogPolicy expected, int bytes) {
        if (expected != policy || expected.generation() != writer.generation()) return LogPolicy.STALE;
        if (closed) return LogPolicy.DISABLED;
        int result = queue.offer(batch, policy, bytes, clock.getAsLong());
        if (result == LogPolicy.ACCEPTED) notifyAll();
        return result;
    }

    synchronized CompletableFuture<Boolean> checkpoint(long generation, long version) {
        boolean stale = policy.generation() != generation || policy.version() != version;
        if (closed || stale || barrier != null) {
            lastRejection = closed ? "closed" : stale ? "stale" : "busy";
            rejections++;
            return CompletableFuture.completedFuture(false);
        }
        barrier = new Checkpoint(policy, queue.prefix(), new CompletableFuture<>());
        lastCheckpoint = "pending";
        notifyAll();
        return barrier.result;
    }

    synchronized String checkpointSummary() {
        return rejections == 0 ? lastCheckpoint
                : lastCheckpoint + " rejected=" + rejections + " lastRejection=" + lastRejection;
    }

    synchronized long losses() {
        long count = queue.lost() + lost.get();
        for (var lane : LogPartition.values()) count += writer.droppedCount(lane);
        return count;
    }

    synchronized java.util.Map<String, Long> health(LogPartition lane) {
        return queue.health(lane, writer, clock.getAsLong());
    }

    private void consume() {
        while (true) {
            AdmissionQueue.Batch batch;
            Checkpoint pending;
            synchronized (this) {
                if (closed) return;
                pending = barrier != null && queue.complete(barrier.prefix) ? barrier : null;
                batch = pending == null ? queue.poll() : null;
                if (pending == null && batch == null) {
                    try { wait(); } catch (InterruptedException stop) { return; }
                    continue;
                }
            }
            if (pending != null) {
                boolean flushed = false;
                try {
                    writer.flush();
                    flushed = true;
                } catch (IOException | RuntimeException ignored) { /* Report a failed barrier. */ }
                boolean ok;
                synchronized (this) {
                    long loss = losses();
                    ok = flushed && !closed && pending.policy == policy && accountedLosses == loss;
                    lastCheckpoint = ok ? "synced" : !flushed ? "flush_failed" : closed ? "closed"
                            : pending.policy != policy ? "stale" : "loss";
                    if (flushed) accountedLosses = loss;
                    barrier = null;
                }
                pending.result.complete(ok);
            } else process(batch);
        }
    }

    private void process(AdmissionQueue.Batch batch) {
        int stale = 0, expired = 0, failed = 0;
        for (var event : batch.events()) {
            long now = clock.getAsLong();
            if (now - batch.admittedMs() >= 300_000) { expired++; continue; }
            if (batch.policy() != policy || !batch.policy().allows(event.level(), event.appRef(), now)) {
                stale++; continue;
            }
            try {
                var safe = event.toBuilder().appRef(alias("app", event.appRef()))
                        .ruleRef(alias("rule", event.ruleRef())).traceRef(alias("trace", event.traceRef())).build();
                var row = com.firesahc.xposed.godmodepro.diagnostics.store.DiagnosticEvent.fromApi(safe, batch.policy().generation());
                LogAppendResult outcome;
                synchronized (this) {
                    if (batch.policy() != policy) { stale++; continue; }
                    outcome = writer.append(batch.lane(), row);
                }
                // The writer already counts queue drops and priority evictions.
                if (outcome != LogAppendResult.ACCEPTED && outcome != LogAppendResult.DROPPED) failed++;
            } catch (Exception failure) { failed++; }
        }
        synchronized (this) { queue.finish(batch, stale, expired, failed); }
    }

    private boolean append(DiagnosticEvent event, LogPolicy expected) {
        if (!expected.allows(event.level(), event.appRef(), clock.getAsLong())) return false;
        int result = offer(List.of(event), expected, 2048);
        if (result != LogPolicy.ACCEPTED) lost.incrementAndGet();
        return result == LogPolicy.ACCEPTED;
    }

    @Override public boolean tryEmit(DiagnosticEvent event) { return append(event, policy); }
    @Override public boolean tryEmit(EventSpec spec) {
        var expected = policy;
        return expected.allows(spec.level(), spec.appRef(), clock.getAsLong())
                && append(spec.factory().get(), expected);
    }
    @Override public boolean tryEmit(Supplier<DiagnosticEvent> factory) { return tryEmit(factory.get()); }
    public LogWriter writer() { return writer; }
    @Override public void close() throws IOException {
        Checkpoint pending;
        synchronized (this) {
            closed = true;
            pending = barrier;
            notifyAll();
        }
        if (pending != null) pending.result.complete(false);
        try { prepare.join(5000); }
        catch (InterruptedException stop) { Thread.currentThread().interrupt(); }
        writer.close();
    }
}
