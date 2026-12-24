package com.firesahc.xposed.godmodepro.diagnostics.store;

import com.firesahc.xposed.godmodepro.BuildConfig;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticCodes;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticEvent;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticLevel;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticRole;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;

/** One manager-only emergency slot, independent of the normal writer. */
public final class CrashJournal implements Thread.UncaughtExceptionHandler {
    private static final String FILE = "manager-crash.pending";
    private static final String TEMP = FILE + ".tmp";
    private static final int MAX_BYTES = 1024;
    private static final Pattern FRAME = Pattern.compile(
            "com[.]firesahc[.]xposed[.]godmodepro[.][A-Za-z0-9_$.]+#([A-Za-z0-9_$]+|<init>|<clinit>)");
    private static final ReentrantLock LOCK = new ReentrantLock();
    private final File root;
    private final LongSupplier generation;
    private final IntSupplier mode;
    private final Thread.UncaughtExceptionHandler previous;
    private final String boot = Long.toHexString(java.util.UUID.randomUUID().getLeastSignificantBits());

    CrashJournal(File root, LongSupplier generation, IntSupplier mode,
                 Thread.UncaughtExceptionHandler previous) {
        this.root = root;
        this.generation = generation;
        this.mode = mode;
        this.previous = previous;
    }

    /** Installed before async storage startup. Never buffer a failure without a known generation. */
    public static final class Startup implements Thread.UncaughtExceptionHandler {
        private final Thread.UncaughtExceptionHandler previous;
        private volatile CrashJournal active;

        Startup(Thread.UncaughtExceptionHandler previous) { this.previous = previous; }

        @Override public void uncaughtException(Thread thread, Throwable failure) {
            CrashJournal journal = active;
            if (journal != null) journal.uncaughtException(thread, failure);
            else if (previous != null) previous.uncaughtException(thread, failure);
        }

        public void attach(DiagnosticsStore store) {
            synchronized (store) {
                if (active != null) return;
                active = new CrashJournal(store.root(), store::generation, store::mode, previous);
                try {
                    active.archive(store.sink().writer());
                } catch (IOException | RuntimeException ignored) {
                    // Keep the committed slot for the next process start.
                }
            }
        }
    }

    public static synchronized Startup installEarly() {
        Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        if (previous instanceof Startup startup) return startup;
        Startup startup = new Startup(previous);
        Thread.setDefaultUncaughtExceptionHandler(startup);
        return startup;
    }

    @Override public void uncaughtException(Thread thread, Throwable failure) {
        try {
            if (mode.getAsInt() != 0 && LOCK.tryLock()) {
                try {
                    recordImmediateCrash(thread, failure);
                } finally {
                    LOCK.unlock();
                }
            }
        } catch (Throwable ignored) {
            // Even a secondary OOM must not replace the original failure.
        } finally {
            if (previous != null) previous.uncaughtException(thread, failure);
        }
    }

    private void recordImmediateCrash(Thread thread, Throwable failure) throws Exception {
        long current = generation.getAsLong();
        if (current <= 0) return;
        String name = thread.getName();
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(
                name.substring(0, Math.min(128, name.length())).getBytes(StandardCharsets.UTF_8));
        String type = failure.getClass().getSimpleName();
        if (!validType(type)) type = "Unknown";
        StringBuilder text = new StringBuilder(MAX_BYTES).append("C1\n").append(current)
                .append('\n').append(System.currentTimeMillis()).append('\n').append(System.nanoTime())
                .append('\n').append(boot).append("\nmanager-v").append(BuildConfig.VERSION_CODE).append('-');
        for (int i = 0; i < 8; i++) text.append(Integer.toHexString(256 + (digest[i] & 255)), 1, 3);
        text.append('\n').append(type).append('\n');
        StackTraceElement[] stack = failure.getStackTrace();
        int count = 0;
        for (int i = 0; i < Math.min(stack.length, 128) && count < DiagnosticEvent.MAX_FRAMES; i++) {
            StackTraceElement frame = stack[i];
            if (frame.getClassName().length() + frame.getMethodName().length() >= DiagnosticEvent.MAX_TEXT) continue;
            String symbol = frame.getClassName() + "#" + frame.getMethodName();
            if (FRAME.matcher(symbol).matches()) {
                text.append(symbol).append('\n');
                count++;
            }
        }
        if (text.length() > MAX_BYTES || mode.getAsInt() == 0 || generation.getAsLong() != current) return;
        Path tmp = root.toPath().resolve(TEMP);
        try {
            try (FileOutputStream out = new FileOutputStream(tmp.toFile())) {
                out.write(text.toString().getBytes(StandardCharsets.US_ASCII));
                out.getFD().sync();
            }
            Files.move(tmp, root.toPath().resolve(FILE), StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private static boolean validType(String type) {
        return type.length() <= DiagnosticEvent.MAX_TEXT && type.matches("[A-Za-z_$][A-Za-z0-9_$]*");
    }

    void archive(LogWriter writer) throws IOException {
        LOCK.lock();
        try {
            Files.deleteIfExists(root.toPath().resolve(TEMP));
            Path file = root.toPath().resolve(FILE);
            if (!Files.exists(file) || mode.getAsInt() == 0 || Files.size(file) > MAX_BYTES) return;
            String text = new String(Files.readAllBytes(file), StandardCharsets.US_ASCII);
            String[] fields = text.split("\n", -1);
            if (!text.endsWith("\n") || fields.length < 8 || fields.length > 8 + DiagnosticEvent.MAX_FRAMES
                    || !fields[0].equals("C1") || !fields[4].matches("[0-9a-f]{1,16}")
                    || !fields[5].matches("manager-v[0-9]{1,10}-[0-9a-f]{16}") || !validType(fields[6])) return;
            long current = generation.getAsLong();
            if (current <= 0) return;
            if (!fields[1].equals(Long.toString(current))) {
                Files.delete(file);
                return;
            }
            DiagnosticEvent event;
            try {
                DiagnosticEvent.Builder builder = DiagnosticEvent.builder(DiagnosticCodes.Code.MANAGER_UNCAUGHT,
                        // Use the recorded boot, not the reader's, so C1 retries keep their identity.
                        DiagnosticLevel.ERROR, DiagnosticRole.MANAGER, fields[5] + "-" + fields[4])
                        .wallTimeMs(Long.parseLong(fields[2])).elapsedNanos(Long.parseLong(fields[3]))
                        .bootScope(fields[4]).errorCode(fields[6]);
                for (int i = 7; i < fields.length - 1; i++) {
                    if (!FRAME.matcher(fields[i]).matches()) return;
                    builder.frame(fields[i]);
                }
                event = builder.build();
            } catch (IllegalArgumentException invalid) {
                return;
            }
            // The sink prepares events asynchronously, outside the writer's flush barrier.
            long failures = writer.failures();
            if (writer.append(LogPartition.MANAGER, event) != LogAppendResult.ACCEPTED) return;
            writer.flush();
            if (writer.failures() == failures) Files.delete(file);
        } finally {
            LOCK.unlock();
        }
    }

    public static void clear(File root) throws IOException {
        LOCK.lock();
        try {
            Files.deleteIfExists(root.toPath().resolve(FILE));
            Files.deleteIfExists(root.toPath().resolve(TEMP));
        } finally {
            LOCK.unlock();
        }
    }
}
