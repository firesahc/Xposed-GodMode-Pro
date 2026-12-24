package com.firesahc.xposed.godmodepro.diagnostics.store;

import android.content.Context;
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
    private volatile boolean synced;
    private volatile boolean clearing;
    public boolean clearing() { return clearing; }
    private volatile long lastRemote;

    private DiagnosticsStore(android.app.Application context) throws IOException {
        this.context = context;
        root = new File(context.getNoBackupFilesDir(), "diagnostics/v1");
        sink = new LogDiagnosticSink(root.toPath());
        var prefs = context.getSharedPreferences("diagnostic-settings", 0);
        long version = prefs.getLong("version", 0);
        if (version == 0) {
            version = UUID.randomUUID().getLeastSignificantBits();
            if (!prefs.edit().putLong("version", version).commit()) throw new IOException();
        }
        sink.policy = new LogPolicy(generation(), version, prefs.getInt("mode", 2), "", 0);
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
    public String health() {
        long dropped = sink.lost.get();
        for (var role : LogPartition.values()) dropped += sink.writer().droppedCount(role);
        return "sync=" + sink.writer().lastSyncMs() + " dropped=" + dropped + " errors=" + sink.writer().failures()
                + " remote=" + lastRemote + " policy=" + (synced ? "sent" : "pending")
                + " lowSpace=" + sink.writer().lowSpace();
    }
    public synchronized void configure(int mode, String pkg) throws IOException {
        if (mode < 0 || mode > 3 || mode == 3 && (pkg == null || pkg.length() > 255 || !pkg.matches("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")))
            throw new IOException("Invalid policy");
        long version = UUID.randomUUID().getLeastSignificantBits();
        if (!context.getSharedPreferences("diagnostic-settings", 0).edit().putLong("version", version)
                .putInt("mode", Math.min(2, mode)).commit()) throw new IOException();
        sink.policy = new LogPolicy(generation(), version, mode, mode == 3 ? pkg : "",
                mode == 3 ? SystemClock.elapsedRealtime() + 900000 : 0);
        synced = false;
        try { Discovery.connect(context).refreshDiagnostics(); }
        catch (Exception ignored) { /* Next handshake reads the saved policy. */ }
    }

    String[] policy() {
        lastRemote = System.currentTimeMillis();
        synced = true;
        return sink.policy.wire(null);
    }

    public int accept(long generation, long version, byte[] encoded) {
        var policy = sink.policy;
        if (encoded == null || encoded.length > 16 * 1024) return INVALID;
        if (generation != generation() || version != policy.version()) return STALE;
        if (policy.mode() == 0) return DISABLED;
        final List<DiagnosticEvent> events;
        try { events = BatchCodec.decode(encoded); }
        catch (RuntimeException invalid) { return INVALID; }
        if (events.isEmpty() || events.size() > 32) return INVALID;
        for (var event : events) if (event.role() == DiagnosticRole.MANAGER) return INVALID;
        lastRemote = System.currentTimeMillis();
        boolean accepted = false;
        for (DiagnosticEvent event : events) accepted |= sink.append(event, policy);
        return accepted ? ACCEPTED : BUSY;
    }

    public synchronized long clear() throws IOException {
        clearing = true;
        int next = Math.min(mode(), 2);
        sink.policy = LogPolicy.UNKNOWN;
        long generation = sink.writer().clear();
        CrashJournal.clear(root);
        sink.rotateKey();
        configure(next, "");
        clearing = false;
        return generation;
    }

    @Override public void close() throws IOException { sink.close(); }
}
