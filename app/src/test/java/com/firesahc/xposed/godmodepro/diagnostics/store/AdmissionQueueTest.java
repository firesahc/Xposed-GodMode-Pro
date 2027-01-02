package com.firesahc.xposed.godmodepro.diagnostics.store;

import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticCodes.Code;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticEvent;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticLevel;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticRole;
import com.firesahc.xposed.godmodepro.diagnostics.core.LogPolicy;
import java.nio.file.Files;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;
import static com.firesahc.xposed.godmodepro.diagnostics.core.LogPolicy.*;

public class AdmissionQueueTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();
    private final LogPolicy basic = new LogPolicy(2, 3, 2, "", 0);
    private final AdmissionQueue queue = new AdmissionQueue();

    @Test public void writerJsonEscapesQuotesAndRemainsOneLine() throws Exception {
        var event = event(DiagnosticRole.SYSTEM).toBuilder().appRef("app\"1\nx").build();
        var stored = com.firesahc.xposed.godmodepro.diagnostics.store.DiagnosticEvent.fromApi(event, 123);
        String line = stored.toJsonLine();
        assertEquals(line.length() - 1, line.indexOf('\n'));
        var json = new org.json.JSONObject(line);
        assertEquals("app\"1\nx", json.getString("appRef"));
        assertEquals("module.init", json.getString("event"));
        assertEquals(1, json.getInt("schema"));
    }

    @Test public void interruptedPolicyRestoreStaysClosedAndCanResumeAfterRestart() throws Exception {
        var root = temp.getRoot().toPath();
        var pending = root.resolve("clear.pending");
        long old;
        try (var sink = new LogDiagnosticSink(root, () -> 1L)) {
            old = sink.writer().generation();
            var policy = new LogPolicy(old, 4, 2, "", 0);
            sink.update(policy);
            assertTrue(sink.tryEmit(event(DiagnosticRole.MANAGER)));
            assertTrue(sink.checkpoint(old, 4).get(5, TimeUnit.SECONDS));
            assertThrows(java.io.IOException.class, () -> DiagnosticsStore.finishClear(root.toFile(), sink,
                    () -> { throw new java.io.IOException("settings unavailable"); }));
            assertTrue(Files.exists(pending));
            assertFalse(Files.exists(root.resolve("alias-" + old)));
            assertFalse(sink.tryEmit(event(DiagnosticRole.MANAGER)));
            assertNotEquals(old, sink.writer().generation());
        }
        try (var sink = new LogDiagnosticSink(root, () -> 1L)) {
            DiagnosticsStore.finishClear(root.toFile(), sink,
                    () -> new LogPolicy(sink.writer().generation(), 5, 2, "", 0));
            assertFalse(Files.exists(pending));
            assertNotEquals(old, sink.policy.generation());
            try (var files = Files.list(root.resolve("manager"))) { assertEquals(0, files.count()); }
            assertTrue(sink.tryEmit(event(DiagnosticRole.MANAGER)));
        }
    }

    private DiagnosticEvent event(DiagnosticRole role) {
        return DiagnosticEvent.builder(Code.MODULE_INIT, DiagnosticLevel.INFO, role, "instance")
                .appRef("example.private").wallTimeMs(System.currentTimeMillis()).build();
    }

    @Test public void admissionIsAtomicEvenWhenOnlyThreeSlotsRemain() {
        var target = event(DiagnosticRole.TARGET);
        for (int i = 0; i < 12; i++)
            assertEquals(ACCEPTED, queue.offer(Collections.nCopies(i == 11 ? 29 : 32, target), basic, 1024, 0));
        var prefix = queue.prefix();
        assertEquals(BUSY, queue.offer(Collections.nCopies(8, target), basic, 128, 0));
        assertArrayEquals(prefix, queue.prefix());
        assertEquals(ACCEPTED, queue.offer(Collections.nCopies(3, target), basic, 128, 0));
        assertEquals(ACCEPTED, queue.offer(List.of(event(DiagnosticRole.MANAGER)), basic, 2048, 0));
        assertEquals(ACCEPTED, queue.offer(List.of(event(DiagnosticRole.SYSTEM)), basic, 256, 0));
        assertEquals(LogPartition.MANAGER, queue.poll().lane());
        assertEquals(LogPartition.SYSTEM, queue.poll().lane());
        assertEquals(LogPartition.TARGET, queue.poll().lane());
    }

    @Test public void rejectsMixedDomainsAndChargesInFlightBytes() {
        var event = event(DiagnosticRole.SYSTEM);
        assertEquals(INVALID, queue.offer(List.of(event, event(DiagnosticRole.TARGET)), basic, 1024, 0));
        assertNull(queue.poll());
        for (int i = 0; i < 6; i++) assertEquals(ACCEPTED, queue.offer(List.of(event), basic, 16384, 0));
        var first = queue.poll();
        assertEquals(BUSY, queue.offer(List.of(event), basic, 1, 0));
        queue.finish(first, 0, 1, 0);
        assertEquals(1, queue.lost());
        assertEquals(ACCEPTED, queue.offer(List.of(event), basic, 1, 0));
    }

    @Test public void checkpointWaitsForAllEarlierLanesButNotLaterOffers() {
        for (var role : DiagnosticRole.values()) queue.offer(List.of(event(role)), basic, 100, 0);
        var frozen = queue.prefix();
        queue.offer(List.of(event(DiagnosticRole.MANAGER)), basic, 100, 0);
        for (int i = 0; i < 3; i++) {
            var next = queue.poll();
            assertFalse(queue.complete(frozen));
            queue.finish(next, 0, 0, 0);
        }
        assertTrue(queue.complete(frozen));
        assertNotNull(queue.poll());
    }

    @Test public void actualRedactionAndWriterAreIncludedInCheckpoint() throws Exception {
        var root = temp.getRoot().toPath();
        try (var sink = new LogDiagnosticSink(root, () -> 1L)) {
            var policy = new LogPolicy(sink.writer().generation(), 4, 2, "", 0);
            sink.update(policy);
            for (var role : DiagnosticRole.values()) {
                assertEquals(ACCEPTED, sink.offer(List.of(event(role)), policy, 256));
            }
            assertTrue(sink.checkpoint(policy.generation(), 4).get(5, TimeUnit.SECONDS));
            for (var lane : LogPartition.values()) {
                assertEquals(1, sink.writer().syncedCount(lane));
                var health = sink.health(lane);
                assertEquals(Long.valueOf(1), health.get("accepted"));
                assertEquals(Long.valueOf(0), health.get("queued"));
                assertEquals(Long.valueOf(1), health.get("synced"));
                assertThrows(UnsupportedOperationException.class, () -> health.put("queued", 100L));
                try (var paths = Files.list(root.resolve(lane.directory()))) {
                    var row = new String(Files.readAllBytes(paths.findFirst().orElseThrow()),
                            java.nio.charset.StandardCharsets.UTF_8);
                    assertFalse(row.contains("example.private"));
                    assertTrue(row.contains("appRef"));
                }
            }
            sink.update(LogPolicy.UNKNOWN);
            assertEquals(STALE, sink.offer(List.of(event(DiagnosticRole.SYSTEM)), policy, 256));
            assertFalse(sink.checkpoint(policy.generation(), 4).get(1, TimeUnit.SECONDS));
        }
    }

    @Test public void rejectionDoesNotOverwriteInFlightCheckpointOrHideLaterLosses() throws Exception {
        try (var sink = new LogDiagnosticSink(temp.getRoot().toPath(), () -> 1L)) {
            var policy = new LogPolicy(sink.writer().generation(), 4, 2, "", 0);
            sink.update(policy);
            java.util.concurrent.CompletableFuture<Boolean> first;
            synchronized (sink) {
                first = sink.checkpoint(policy.generation(), 4);
                assertFalse(sink.checkpoint(policy.generation(), 4).join());
                assertEquals("pending rejected=1 lastRejection=busy", sink.checkpointSummary());
            }
            assertTrue(first.get(5, TimeUnit.SECONDS));
            assertEquals("synced rejected=1 lastRejection=busy", sink.checkpointSummary());
            assertFalse(sink.checkpoint(policy.generation(), 5).join());
            sink.lost.incrementAndGet();
            assertFalse(sink.checkpoint(policy.generation(), 4).get(5, TimeUnit.SECONDS));
            assertEquals("loss rejected=2 lastRejection=stale", sink.checkpointSummary());
            assertTrue(sink.checkpoint(policy.generation(), 4).get(5, TimeUnit.SECONDS));
        }
    }
}
