package com.firesahc.xposed.godmodepro.diagnostics.store;

import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;
import java.io.IOException;
import java.nio.file.attribute.FileTime;
import static org.junit.Assert.assertThrows;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class LogWriterTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();
    @Test public void writesJsonLinesAndRotatesPerPartition() throws Exception {
        Path root = temp.newFolder().toPath();
        LogWriterConfig config = LogWriterConfig.builder()
                .segmentBytes(160)
                .maxEventBytes(512)
                .quota(LogPartition.MANAGER, 480)
                .quota(LogPartition.SYSTEM, 400)
                .quota(LogPartition.TARGET, 400)
                .build();
        try (LogWriter writer = new LogWriter(root, config)) {
            long generation = writer.generation();
            for (int i = 0; i < 8; i++) {
                assertEquals(LogAppendResult.ACCEPTED, writer.append(LogPartition.MANAGER,
                        event(generation, i).field("payload", "value-" + i).build()));
            }
            writer.flush();
        }
        List<Path> segments;
        try (var files = Files.list(root.resolve("manager"))) {
            segments = files.sorted().collect(Collectors.toList());
        }
        assertEquals(3, segments.size());
        long total = 0;
        for (Path segment : segments) {
            assertTrue(Files.size(segment) <= 160);
            total += Files.size(segment);
        }
        assertTrue(total <= 480);
        assertTrue(segments.get(0).toString().endsWith(".jsonl"));
        String content = readUtf8(segments.get(0));
        assertTrue(content.contains("\"event\":\"test.event\""));
        assertFalse(content.contains("\n\n"));
    }

    @Test public void recoversPartialTailAndContinuesCurrentOpenSegment() throws Exception {
        Path root = temp.newFolder().toPath();
        Files.createDirectories(root.resolve("manager"));
        Files.write(root.resolve("generation"), "7".getBytes(StandardCharsets.UTF_8));
        String valid = event(7, 1).build().toJsonLine();
        Files.write(root.resolve("manager/segment-000001.open"),
                (valid + "{\"partial\":").getBytes(StandardCharsets.UTF_8));
        LogWriterConfig config = LogWriterConfig.builder().segmentBytes(512).build();
        try (LogWriter writer = new LogWriter(root, config)) {
            assertEquals(7, writer.generation());
            assertEquals(LogAppendResult.ACCEPTED, writer.append(LogPartition.MANAGER, event(7, 2).build()));
            writer.flush();
        }
        String recovered = readUtf8(root.resolve("manager/segment-000001.open"));
        assertEquals(2, recovered.lines().count());
        assertFalse(recovered.contains("partial"));
    }

    @Test public void clearAdvancesGenerationAndRejectsQueuedOldEvents() throws Exception {
        Path root = temp.newFolder().toPath();
        LogWriterConfig config = LogWriterConfig.builder().queueCapacity(16).build();
        try (LogWriter writer = new LogWriter(root, config)) {
            long oldGeneration = writer.generation();
            assertEquals(LogAppendResult.ACCEPTED, writer.append(LogPartition.SYSTEM, event(oldGeneration, 1).build()));
            long newGeneration = writer.clear();
            assertTrue(newGeneration > 0 && newGeneration != oldGeneration);
            assertEquals(LogAppendResult.STALE_GENERATION,
                    writer.append(LogPartition.SYSTEM, event(oldGeneration, 2).build()));
            assertEquals(LogAppendResult.ACCEPTED,
                    writer.append(LogPartition.SYSTEM, event(newGeneration, 3).build()));
            writer.flush();
        }
        List<Path> files;
        try (var stream = Files.list(root.resolve("system"))) { files = stream.collect(Collectors.toList()); }
        assertEquals(1, files.size());
        assertEquals(1, Files.readAllLines(files.get(0), StandardCharsets.UTF_8).size());
    }

    @Test public void fullQueueDropsLowPriorityButKeepsHigherPriorityEvent() {
        BoundedPartitionQueue queue = new BoundedPartitionQueue(2);
        queue.offer(event(1, 1).build());
        queue.offer(event(1, 2).build());
        assertTrue(queue.offer(event(1, 3, DiagnosticLevel.ERROR).build()));
        assertEquals(1, queue.dropped());
        assertEquals(DiagnosticLevel.INFO, queue.poll().level());
        assertEquals(DiagnosticLevel.ERROR, queue.poll().level());
    }

    @Test(timeout = 5000) public void flushForcesEntirePrefixBeforeClose() throws Exception {
        Path root = temp.newFolder().toPath();
        try (LogWriter writer = new LogWriter(root, LogWriterConfig.builder().build())) {
            for (int i = 0; i < 120; i++) for (LogPartition p : LogPartition.values()) {
                assertEquals(LogAppendResult.ACCEPTED, writer.append(p, event(writer.generation(), i).build()));
            }
            writer.flush();
            assertTrue(writer.lastSyncMs() > 0);
            assertEquals(0, writer.failures());
            for (LogPartition p : LogPartition.values()) {
                assertEquals(120, Files.readAllLines(root.resolve(p.directory()+"/segment-000001.open")).size());
            }
        }
    }

    @Test(timeout = 5000) public void idleDirtyWriterForcesWithoutFlush() throws Exception {
        Path root = temp.newFolder().toPath();
        try (LogWriter writer = new LogWriter(root, LogWriterConfig.builder().syncIntervalMs(25).build())) {
            writer.append(LogPartition.SYSTEM, event(writer.generation(), 1).build());
            for (int i = 0; i < 200 && writer.lastSyncMs() == 0; i++) Thread.sleep(10);
            assertTrue(writer.lastSyncMs() > 0);
        }
    }

    @Test(timeout = 5000) public void diskFailureIsLocalAndCanRecover() throws Exception {
        Path root = temp.newFolder().toPath();
        Path target = root.resolve("target");
        try (LogWriter writer = new LogWriter(root, LogWriterConfig.builder().build())) {
            Files.delete(target);
            Files.createFile(target);
            writer.append(LogPartition.TARGET, event(writer.generation(), 1).build());
            writer.append(LogPartition.SYSTEM, event(writer.generation(), 2).build());
            assertThrows(IOException.class, writer::flush);
            assertTrue(writer.failures() > 0);
            assertTrue(Files.size(root.resolve("system/segment-000001.open")) > 0);
            Files.delete(target);
            writer.append(LogPartition.TARGET, event(writer.generation(), 3).build());
            writer.flush();
            assertEquals(2, Files.readAllLines(target.resolve("segment-000001.open")).size());
            assertEquals(2, writer.appendedCount(LogPartition.TARGET));
            assertEquals(2, writer.syncedCount(LogPartition.TARGET));
        }
    }

    @Test(timeout = 5000) public void lowSpaceRetainsBoundedPrefixUntilRecovery() throws Exception {
        Path root = temp.newFolder().toPath();
        AtomicLong free = new AtomicLong(1);
        LogPartition role = LogPartition.SYSTEM;
        try (LogWriter writer = new LogWriter(root, LogWriterConfig.builder().queueBytes(256).build(), free::get)) {
            DiagnosticEvent line = event(writer.generation(), 1).field("payload", "界".repeat(20)).build();
            assertEquals(LogAppendResult.ACCEPTED, writer.append(role, line));
            assertThrows(IOException.class, writer::flush);
            assertTrue(writer.lowSpace());
            assertEquals(LogAppendResult.DROPPED, writer.append(role, line));
            assertEquals(1, writer.droppedCount(role));
            free.set(48L << 20);
            assertThrows(IOException.class, writer::flush);
            assertEquals(0, writer.appendedCount(role));
            free.set(64L << 20);
            writer.flush();
            assertEquals(1, writer.appendedCount(role));
            assertEquals(1, writer.syncedCount(role));
            assertEquals(line.toJsonLine(), readUtf8(root.resolve("system/segment-000001.open")));
        }
    }

    @Test(timeout = 5000) public void closeReportsPausedQueueWithoutWaitingForSpace() throws Exception {
        LogWriter writer = new LogWriter(temp.newFolder().toPath(), LogWriterConfig.builder().build(), () -> 0);
        writer.append(LogPartition.SYSTEM, event(writer.generation(), 1).build());
        assertThrows(IOException.class, writer::close);
        assertEquals(0, writer.syncedCount(LogPartition.SYSTEM));
    }

    @Test(timeout = 5000) public void reopenedChannelCannotClaimDiscardedWrites() throws Exception {
        LogPartition role = LogPartition.SYSTEM;
        try (LogWriter writer = new LogWriter(temp.newFolder().toPath(),
                LogWriterConfig.builder().syncIntervalMs(60000).build())) {
            writer.append(role, event(writer.generation(), 1).build());
            for (int i = 0; i < 200 && writer.appendedCount(role) == 0; i++) Thread.sleep(10);
            assertEquals(1, writer.appendedCount(role));
            assertEquals(0, writer.syncedCount(role));
            writer.clear();
            writer.append(role, event(writer.generation(), 2).build());
            writer.flush();
            writer.flush();
            assertEquals(2, writer.appendedCount(role));
            assertEquals(1, writer.syncedCount(role));
        }
    }

    @Test public void resumesInterruptedDeletionWithCommittedGeneration() throws Exception {
        Path root = temp.newFolder().toPath();
        LogWriterConfig config = LogWriterConfig.builder().build();
        Path obstacle = root.resolve("manager/segment-000002.jsonl");
        long old, next;
        try (LogWriter writer = new LogWriter(root, config)) {
            old = writer.generation();
            writer.append(LogPartition.TARGET, event(old, 1).build());
            writer.flush();
            Files.createDirectory(obstacle);
            Files.createFile(obstacle.resolve("child"));
            assertThrows(IOException.class, writer::clear);
            next = writer.generation();
            assertTrue(next > 0 && next != old);
            assertEquals(next + ":clearing", readUtf8(root.resolve("generation")));
            assertEquals(LogAppendResult.STALE_GENERATION, writer.append(LogPartition.SYSTEM, event(old, 1).build()));
        }
        Files.delete(obstacle.resolve("child"));
        Files.delete(obstacle);
        try (LogWriter writer = new LogWriter(root, config)) {
            assertEquals(next, writer.generation());
            assertEquals(Long.toString(next), readUtf8(root.resolve("generation")));
            assertFalse(Files.exists(root.resolve("target/segment-000001.open")));
        }
    }

    @Test public void startupPrunesExpiredAndExcessSegmentsPerRole() throws Exception {
        Path root = temp.newFolder().toPath();
        Files.write(root.resolve("generation"), "9".getBytes(StandardCharsets.UTF_8));
        FileTime age = FileTime.fromMillis(System.currentTimeMillis() - 4 * 86_400_000L);
        for (LogPartition p : LogPartition.values()) {
            Path dir = Files.createDirectory(root.resolve(p.directory()));
            Files.setLastModifiedTime(Files.createFile(dir.resolve("segment-000001.jsonl")), age);
        }
        for (int i = 2; i <= 6; i++) Files.createFile(root.resolve("manager/segment-00000" + i + ".jsonl"));
        try (LogWriter writer = new LogWriter(root, LogWriterConfig.builder().build())) {
            assertEquals(0, writer.failures());
            assertFalse(Files.exists(root.resolve("target/segment-000001.jsonl")));
            assertTrue(Files.exists(root.resolve("system/segment-000001.jsonl")));
            try (var files = Files.list(root.resolve("manager"))) { assertEquals(4, files.count()); }
        }
    }

    private static String readUtf8(Path path) throws IOException {
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
    }

    private static DiagnosticEvent.Builder event(long generation, int index) {
        return DiagnosticEvent.builder(generation, index, DiagnosticLevel.INFO, "test", "test.event")
                .field("index", index);
    }

    private static DiagnosticEvent.Builder event(long generation, int index, DiagnosticLevel level) {
        return DiagnosticEvent.builder(generation, index, level, "test", "test.event")
                .field("index", index);
    }
}
