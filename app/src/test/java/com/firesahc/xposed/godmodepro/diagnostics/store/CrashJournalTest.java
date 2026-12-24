package com.firesahc.xposed.godmodepro.diagnostics.store;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class CrashJournalTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();

    private Path pending() { return temp.getRoot().toPath().resolve("manager-crash.pending"); }

    private LogWriter writer() throws IOException {
        return new LogWriter(temp.getRoot().toPath(), LogWriterConfig.builder().build());
    }

    private CrashJournal journal(LogWriter writer) {
        return new CrashJournal(temp.getRoot(), writer::generation, () -> 2, null);
    }

    @Test public void legacySlotKeepsIdentityOnRetryButNotAcrossBoots() throws Exception {
        try (LogWriter writer = writer()) {
            String source = "manager-v617-0123456789abcdef";
            for (String boot : new String[]{"abc", "abc", "def"}) {
                String slot = "C1\n" + writer.generation() + "\n" + System.currentTimeMillis()
                        + "\n123\n" + boot + "\n" + source + "\nIllegalStateException\n";
                Files.write(pending(), slot.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                journal(writer).archive(writer);
                assertFalse(Files.exists(pending()));
            }
            var rows = Files.readAllLines(temp.getRoot().toPath().resolve("manager/segment-000001.open"));
            assertEquals(3, rows.size());
            assertTrue(rows.get(0).contains(source + "-abc"));
            assertTrue(rows.get(1).contains(source + "-abc"));
            assertTrue(rows.get(2).contains(source + "-def"));
        }
    }

    @Test public void earlyAndUnknownGenerationDelegateWithoutTouchingPreviousSlot() throws Exception {
        Thread thread = Thread.currentThread();
        Throwable failure = new Error("not recorded");
        AtomicInteger calls = new AtomicInteger();
        Thread.UncaughtExceptionHandler previous = (t, e) -> {
            assertSame(thread, t);
            assertSame(failure, e);
            calls.incrementAndGet();
        };
        new CrashJournal.Startup(previous).uncaughtException(thread, failure);
        try (LogWriter writer = writer()) {
            journal(writer).uncaughtException(thread, new IllegalStateException());
            byte[] original = Files.readAllBytes(pending());
            CrashJournal unknown = new CrashJournal(temp.getRoot(), () -> 0, () -> 2, previous);
            unknown.uncaughtException(thread, failure);
            unknown.archive(writer);
            assertArrayEquals(original, Files.readAllBytes(pending()));
            assertEquals(2, calls.get());
        }
    }

    @Test public void restartArchivesOnlyLatestSanitizedCrashOnce() throws Exception {
        Thread thread = new Thread("private-thread");
        Throwable failure = new IllegalStateException("private-message", new Exception("private-cause"));
        StackTraceElement[] frames = new StackTraceElement[1000];
        frames[0] = new StackTraceElement("private.Host", "privateMethod", "private.java", 12);
        frames[1] = new StackTraceElement(getClass().getName(), "bad\nprivate", null, 0);
        for (int i = 2; i < frames.length; i++) {
            frames[i] = new StackTraceElement(getClass().getName(), "call" + i, "private.java", i);
        }
        failure.setStackTrace(frames);
        try (LogWriter writer = writer()) {
            journal(writer).uncaughtException(thread, new NullPointerException());
            assertTrue(new String(Files.readAllBytes(pending())).contains("NullPointerException"));
            journal(writer).uncaughtException(thread, failure);
            assertTrue(Files.size(pending()) <= 1024);
            assertFalse(new String(Files.readAllBytes(pending())).contains("private"));
        }
        try (LogWriter writer = writer()) {
            journal(writer).archive(writer);
            assertFalse(Files.exists(pending()));
            journal(writer).archive(writer);
            String row = new String(Files.readAllBytes(temp.getRoot().toPath().resolve("manager/segment-000001.open")));
            assertEquals(1, row.lines().count());
            assertTrue(row.contains("manager.uncaught"));
            assertTrue(row.contains("IllegalStateException"));
            assertTrue(row.contains("#call9"));
            assertFalse(row.contains("#call10"));
            assertFalse(row.contains("private"));
            assertFalse(row.contains("NullPointerException"));
        }
    }

    @Test public void rejectionAndFlushFailurePreserveSlotForRetry() throws Exception {
        LogWriter closed = writer();
        journal(closed).uncaughtException(Thread.currentThread(), new Error());
        closed.close();
        journal(closed).archive(closed);
        byte[] original = Files.readAllBytes(pending());
        try (LogWriter writer = writer()) {
            Path manager = temp.getRoot().toPath().resolve("manager");
            Files.delete(manager);
            Files.createFile(manager);
            assertThrows(IOException.class, () -> journal(writer).archive(writer));
            assertTrue(writer.failures() > 0);
            assertArrayEquals(original, Files.readAllBytes(pending()));
            Files.delete(manager);
            journal(writer).archive(writer);
            assertFalse(Files.exists(pending()));
        }
    }

    @Test public void disabledAndBrokenStorageStillDelegateOriginalFailure() throws Exception {
        Thread thread = Thread.currentThread();
        Throwable failure = new Error("original");
        AtomicInteger calls = new AtomicInteger();
        Thread.UncaughtExceptionHandler previous = (t, e) -> {
            assertSame(thread, t);
            assertSame(failure, e);
            calls.incrementAndGet();
        };
        new CrashJournal(temp.getRoot(), () -> 1, () -> 0, previous).uncaughtException(thread, failure);
        assertFalse(Files.exists(pending()));
        new CrashJournal(temp.newFile(), () -> 1, () -> 2, previous).uncaughtException(thread, failure);
        assertEquals(2, calls.get());
    }

    @Test public void staleGenerationAndOversizedInputNeverReachWriter() throws Exception {
        try (LogWriter writer = writer()) {
            CrashJournal stale = new CrashJournal(temp.getRoot(), () -> writer.generation() ^ 1, () -> 1, null);
            stale.uncaughtException(Thread.currentThread(), new Error());
            assertTrue(Files.exists(pending()));
            journal(writer).archive(writer);
            assertFalse(Files.exists(pending()));
            Files.write(pending(), new byte[1025]);
            journal(writer).archive(writer);
            assertFalse(Files.exists(temp.getRoot().toPath().resolve("manager/segment-000001.open")));
        }
    }

    @Test public void clearOnlyRemovesJournalAndTemporaryFile() throws Exception {
        Path other = temp.newFile().toPath();
        Path tmp = Path.of(pending() + ".tmp");
        Files.createFile(pending());
        Files.createFile(tmp);
        CrashJournal.clear(temp.getRoot());
        CrashJournal.clear(temp.getRoot());
        assertFalse(Files.exists(pending()));
        assertFalse(Files.exists(tmp));
        assertTrue(Files.exists(other));
    }
}
