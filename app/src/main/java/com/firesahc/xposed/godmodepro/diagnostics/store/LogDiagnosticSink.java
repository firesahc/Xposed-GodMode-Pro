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
import java.util.concurrent.*;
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
    private final ThreadPoolExecutor prepare = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(256), r -> new Thread(r, "GodModePro-redact"));

    LogDiagnosticSink(Path root) throws IOException {
        this.root = root;
        writer = new LogWriter(root, LogWriterConfig.builder().build());
        rotateKey();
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

    boolean append(DiagnosticEvent event, LogPolicy expected) {
        if (expected != policy || !expected.allows(event.level(), event.appRef(), SystemClock.elapsedRealtime())) return false;
        try {
            prepare.execute(() -> {
                if (policy != expected) return;
                try {
                    var safe = event.toBuilder().appRef(alias("app", event.appRef()))
                            .ruleRef(alias("rule", event.ruleRef())).traceRef(alias("trace", event.traceRef())).build();
                    var row = com.firesahc.xposed.godmodepro.diagnostics.store.DiagnosticEvent.fromApi(safe, expected.generation());
                    if (policy == expected && writer.append(LogPartition.valueOf(safe.role().name()), row)
                            != LogAppendResult.ACCEPTED) lost.incrementAndGet();
                } catch (Exception failure) { lost.incrementAndGet(); }
            });
            return true;
        } catch (RejectedExecutionException full) { lost.incrementAndGet(); return false; }
    }

    @Override public boolean tryEmit(DiagnosticEvent event) { return append(event, policy); }
    @Override public boolean tryEmit(EventSpec spec) {
        var expected = policy;
        return expected.allows(spec.level(), spec.appRef(), SystemClock.elapsedRealtime())
                && append(spec.factory().get(), expected);
    }
    @Override public boolean tryEmit(Supplier<DiagnosticEvent> factory) { return tryEmit(factory.get()); }
    @Override public boolean tryEmitImmediate(CrashSpec crash) { return false; }
    public LogWriter writer() { return writer; }
    @Override public void close() throws IOException { prepare.shutdownNow(); writer.close(); }
}
