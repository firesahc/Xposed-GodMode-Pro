package com.firesahc.xposed.godmodepro.diagnostics.store;

import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticEvent;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticCodes;
import com.firesahc.xposed.godmodepro.diagnostics.core.LogPolicy;
import java.util.ArrayDeque;
import java.util.EnumMap;
import java.util.List;

/** All access under the sink monitor. One consumer; a ticket never crosses lanes. */
final class AdmissionQueue {
    record Batch(LogPartition lane, LogPolicy policy, List<DiagnosticEvent> events,
                 int bytes, long admittedMs, long ticket) {}

    private static final LogPartition[] ORDER = LogPartition.values();
    private final EnumMap<LogPartition, Lane> lanes = new EnumMap<>(LogPartition.class);
    private int cursor;

    private static final class Lane {
        final ArrayDeque<Batch> batches = new ArrayDeque<>();
        int bytes, count;
        long accepted, completed, busy, expired, stale, failed;
    }

    AdmissionQueue() {
        for (var role : ORDER) lanes.put(role, new Lane());
    }

    int offer(List<DiagnosticEvent> events, LogPolicy policy, int bytes, long now) {
        if (events.isEmpty() || bytes <= 0) return LogPolicy.INVALID;
        var role = events.get(0).role();
        boolean urgent = true;
        for (var event : events) {
            if (role != event.role()) return LogPolicy.INVALID;
            try { DiagnosticCodes.validate(event); }
            catch (IllegalArgumentException invalid) { return LogPolicy.INVALID; }
            if (!policy.allows(event.level(), event.appRef(), now)) return LogPolicy.DISABLED;
            urgent &= event.level().isAtLeast(com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticLevel.WARN);
        }
        var lane = LogPartition.valueOf(role.name());
        var q = lanes.get(lane);
        // Reserve half of each domain's pipeline budget for the downstream writer.
        int limit = (lane == LogPartition.TARGET ? 512 : 256);
        if (!urgent) limit = limit * 3 / 4;
        if (events.size() > limit - q.count || bytes > limit * 512 - q.bytes) {
            q.busy += events.size();
            return LogPolicy.BUSY;
        }
        q.accepted += events.size();
        q.count += events.size();
        q.bytes += bytes;
        q.batches.addLast(new Batch(lane, policy, List.copyOf(events), bytes, now, q.accepted));
        return LogPolicy.ACCEPTED;
    }

    Batch poll() {
        for (int i = 0; i < ORDER.length; i++) {
            var q = lanes.get(ORDER[cursor]);
            cursor = (cursor + 1) % ORDER.length;
            var batch = q.batches.pollFirst();
            if (batch != null) return batch;
        }
        return null;
    }

    void finish(Batch batch, int stale, int expired, int failed) {
        var q = lanes.get(batch.lane);
        q.completed = batch.ticket;
        q.count -= batch.events.size();
        q.bytes -= batch.bytes;
        q.stale += stale;
        q.expired += expired;
        q.failed += failed;
    }

    long[] prefix() {
        long[] result = new long[ORDER.length];
        for (var lane : ORDER) result[lane.ordinal()] = lanes.get(lane).accepted;
        return result;
    }

    boolean complete(long[] prefix) {
        for (var lane : ORDER) if (lanes.get(lane).completed < prefix[lane.ordinal()]) return false;
        return true;
    }

    long lost() {
        long total = 0;
        for (var q : lanes.values()) total += q.expired + q.stale + q.failed;
        return total;
    }

    java.util.Map<String, Long> health(LogPartition lane, LogWriter writer, long now) {
        var q = lanes.get(lane);
        var stats = new java.util.LinkedHashMap<String, Long>();
        stats.put("queued", (long) q.count);
        stats.put("bytes", (long) q.bytes);
        stats.put("oldestWaitingMs", q.batches.isEmpty() ? 0L : Math.max(0, now - q.batches.peek().admittedMs));
        stats.put("accepted", q.accepted);
        stats.put("processed", q.completed);
        stats.put("busy", q.busy);
        stats.put("expired", q.expired);
        stats.put("stale", q.stale);
        stats.put("failed", q.failed);
        stats.put("writerDropped", writer.droppedCount(lane));
        stats.put("appended", writer.appendedCount(lane));
        stats.put("synced", writer.syncedCount(lane));
        return java.util.Collections.unmodifiableMap(stats);
    }
}
