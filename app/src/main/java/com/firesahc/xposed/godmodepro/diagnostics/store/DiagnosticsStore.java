package com.firesahc.xposed.godmodepro.diagnostics.store;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import android.os.SystemClock;
import com.firesahc.xposed.godmodepro.diagnostics.core.LogPolicy;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticRole;
import com.firesahc.xposed.godmodepro.ipc.Discovery;
import java.io.File;
import java.util.UUID;

import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticEvent;
import com.firesahc.xposed.godmodepro.diagnostics.core.BatchCodec;

import java.io.IOException;
import java.util.List;

/** Manager-process owner of the diagnostic writer. */
public final class DiagnosticsStore implements AutoCloseable {
    public static final int ACCEPTED = 0;
    public static final int BUSY = 1;
    public static final int STALE = 2;
    public static final int INVALID = 3;
    public static final int DISABLED = 4;

    private static volatile DiagnosticsStore shared;
    private final LogDiagnosticSink sink;
    private final android.app.Application context;
    private final File root;
    private volatile LogPolicy fetched;
    private record Receipt(LogPolicy policy, int confirmed, int total, long time) {}
    private volatile Receipt receipt;

    void applied(long generation, long version, int confirmed, int total) {
        var current = sink.policy;
        if (generation == current.generation() && version == current.version() && generation > 0
                && confirmed >= 0 && confirmed <= total && total <= 64)
            receipt = new Receipt(current, confirmed, total, System.currentTimeMillis());
    }
    private final AtomicLong invalidBatches = new AtomicLong();
    private final AtomicLong staleBatches = new AtomicLong();
    private final AtomicLong disabledBatches = new AtomicLong();
    // Notifications are hints, never part of the local settings or clear transaction.
    private final ThreadPoolExecutor hints = new ThreadPoolExecutor(0, 1, 10, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(1), r -> new Thread(r, "GodModePro-log-policy"),
            new ThreadPoolExecutor.DiscardPolicy());
    private final Path pending;
    private int resumeMode;
    private volatile boolean clearing;
    public boolean clearing() { return clearing; }
    private volatile long lastRemote;

    private DiagnosticsStore(android.app.Application context) throws IOException {
        this.context = context;
        root = new File(context.getNoBackupFilesDir(), "diagnostics/v1");
        pending = root.toPath().resolve("clear.pending");
        var prefs = context.getSharedPreferences("diagnostic-settings", 0);
        long version = prefs.getLong("version", 0);
        if (version == 0) {
            version = UUID.randomUUID().getLeastSignificantBits();
            if (!prefs.edit().putLong("version", version).commit()) throw new IOException();
        }
        resumeMode = prefs.getInt("mode", 2);
        sink = new LogDiagnosticSink(root.toPath());
        try {
            if (!Files.notExists(pending)) recoverClear();
            else sink.update(new LogPolicy(generation(), version, resumeMode, "", 0));
        } catch (IOException | RuntimeException failure) {
            sink.close();
            throw failure;
        }
    }

    public static synchronized DiagnosticsStore install(android.app.Application context) throws IOException {
        if (shared == null) shared = new DiagnosticsStore(context);
        return shared;
    }

    public static DiagnosticsStore get() { return shared; }

    public LogDiagnosticSink sink() { return sink; }
    public long generation() { return sink.writer().generation(); }

    public File root() { return root; }
    public int mode() { return sink.policy.mode() == 3 && remainingMs() == 0 ? 2 : sink.policy.mode(); }
    public String detailPackage() { return mode() == 3 ? sink.policy.target() : ""; }
    public long remainingMs() { return Math.max(0, sink.policy.until() - SystemClock.elapsedRealtime()); }
    public record Health(String policy, int confirmed, int targets, long observedMs,
                         long syncMs, long remoteMs, long dropped, long errors, boolean lowSpace,
                         String checkpoint, long invalidBatches, long staleBatches, long disabledBatches,
                         java.util.Map<String, java.util.Map<String, Long>> lanes) {}

    public Health snapshot() {
        var writer = sink.writer();
        var ack = receipt;
        var policy = sink.policy;
        boolean applied = ack != null && ack.policy == policy;
        var lanes = new java.util.LinkedHashMap<String, java.util.Map<String, Long>>();
        for (var lane : LogPartition.values()) lanes.put(lane.name(), sink.health(lane));
        return new Health(applied ? "applied" : fetched == policy ? "read" : "pending",
                applied ? ack.confirmed : 0, applied ? ack.total : 0, applied ? ack.time : 0,
                writer.lastSyncMs(), lastRemote, sink.losses(), writer.failures(), writer.lowSpace(),
                sink.checkpointSummary(), invalidBatches.get(), staleBatches.get(), disabledBatches.get(),
                java.util.Collections.unmodifiableMap(lanes));
    }

    public synchronized void configure(int mode, String pkg) throws IOException {
        if (clearing) throw new IOException("Clear pending");
        sink.update(save(mode, pkg));
        refresh();
    }

    private LogPolicy save(int mode, String pkg) throws IOException {
        if (mode < 0 || mode > 3 || mode == 3 && (pkg == null || pkg.length() > 255 || !pkg.matches("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")))
            throw new IOException("Invalid policy");
        long version = UUID.randomUUID().getLeastSignificantBits();
        if (!context.getSharedPreferences("diagnostic-settings", 0).edit().putLong("version", version)
                .putInt("mode", Math.min(2, mode)).commit()) throw new IOException();
        return new LogPolicy(generation(), version, mode, mode == 3 ? pkg : "",
                mode == 3 ? SystemClock.elapsedRealtime() + 900000 : 0);
    }

    private void refresh() {
        hints.execute(() -> {
            try { Discovery.connect(context).refreshDiagnostics(); }
            catch (Exception | LinkageError ignored) { /* Next handshake reads the saved policy. */ }
        });
    }

    String[] policy() {
        lastRemote = System.currentTimeMillis();
        var current = sink.policy;
        fetched = current;
        if (current.mode() == 3 && current.until() <= SystemClock.elapsedRealtime())
            return new LogPolicy(current.generation(), current.version(), 2, "", 0).wire(null);
        return current.wire(null);
    }

    public int accept(long generation, long version, byte[] encoded) {
        int result = admit(generation, version, encoded);
        switch (result) {
            case INVALID -> invalidBatches.incrementAndGet();
            case STALE -> staleBatches.incrementAndGet();
            case DISABLED -> disabledBatches.incrementAndGet();
        }
        return result;
    }

    private int admit(long generation, long version, byte[] encoded) {
        var policy = sink.policy;
        if (encoded == null || encoded.length > BatchCodec.MAX_BATCH_BYTES) return INVALID;
        if (clearing || generation != policy.generation() || version != policy.version()) return STALE;
        if (policy.mode() == 0) return DISABLED;
        final List<DiagnosticEvent> events;
        try { events = BatchCodec.decode(encoded); }
        catch (RuntimeException invalid) { return INVALID; }
        if (events.isEmpty()) return INVALID;
        for (var event : events) if (event.role() == DiagnosticRole.MANAGER) return INVALID;
        lastRemote = System.currentTimeMillis();
        return sink.offer(events, policy, encoded.length);
    }

    public synchronized long clear() throws IOException {
        if (!clearing) resumeMode = Math.min(mode(), 2);
        recoverClear();
        refresh();
        return generation();
    }

    // Writer owns generation. This outer intent also covers the journal, key and settings.
    // No events can be admitted before recovery, so restarting the whole clear is safe.
    private void recoverClear() throws IOException {
        clearing = true;
        finishClear(root, sink, () -> save(resumeMode, ""));
        clearing = false;
    }

    interface PolicySave { LogPolicy save() throws IOException; }

    static void finishClear(File root, LogDiagnosticSink sink, PolicySave restore) throws IOException {
        Path pending = root.toPath().resolve("clear.pending");
        sink.update(LogPolicy.UNKNOWN);
        if (Files.notExists(pending)) Files.createFile(pending);
        LogWriter.syncDirectory(root.toPath());
        sink.writer().clear();
        CrashJournal.clear(root);
        sink.rotateKey();
        LogWriter.syncDirectory(root.toPath());
        var next = restore.save();
        Files.delete(pending);
        LogWriter.syncDirectory(root.toPath());
        sink.update(next);
    }

    @Override public void close() throws IOException {
        hints.shutdownNow();
        sink.close();
    }
}
