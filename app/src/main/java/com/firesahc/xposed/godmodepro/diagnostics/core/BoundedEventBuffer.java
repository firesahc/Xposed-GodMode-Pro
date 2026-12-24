package com.firesahc.xposed.godmodepro.diagnostics.core;

import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticEvent;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticLevel;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.function.LongSupplier;
import java.util.function.IntConsumer;

public final class BoundedEventBuffer {
    public enum OfferResult { ACCEPTED, DROPPED_INCOMING, EVICTED_LOWER_PRIORITY, REJECTED_TOO_LARGE }

    private final int maxEvents;
    private final int maxBytes;
    private final ArrayDeque<Entry> entries = new ArrayDeque<>();
    private int bytes;
    private final long ttlMs;
    private final LongSupplier clock;
    private final IntConsumer expired, evictedCount;
    private long batchDeadline = Long.MAX_VALUE;

    public BoundedEventBuffer(int maxEvents, int maxBytes) {
        this(maxEvents, maxBytes, Long.MAX_VALUE, () -> 0L, n -> {}, n -> {});
    }

    public BoundedEventBuffer(int maxEvents, int maxBytes, long ttlMs, LongSupplier clock,
                              IntConsumer expired, IntConsumer evictedCount) {
        if (ttlMs <= 0) throw new IllegalArgumentException("invalid TTL");
        this.ttlMs = ttlMs;
        this.clock = clock;
        this.expired = expired;
        this.evictedCount = evictedCount;
        if (maxEvents <= 0 || maxBytes <= 0) throw new IllegalArgumentException("buffer limits must be positive");
        this.maxEvents = maxEvents;
        this.maxBytes = maxBytes;
    }

    public synchronized OfferResult offer(DiagnosticEvent event) {
        if (event == null) throw new IllegalArgumentException("event is required");
        long now = purge();
        int size = estimateBytes(event);
        if (size > maxBytes) return OfferResult.REJECTED_TOO_LARGE;
        boolean evicted = false;
        boolean priority = event.level().isAtLeast(DiagnosticLevel.WARN);
        int limit = priority ? maxEvents : maxEvents - maxEvents / 4;
        int byteLimit = priority ? maxBytes : maxBytes - maxBytes / 4;
        if (size > byteLimit) return OfferResult.REJECTED_TOO_LARGE;
        while (!entries.isEmpty() && (entries.size() >= limit || bytes + size > byteLimit)) {
            Entry victim = null;
            for (Entry entry : entries) {
                if (!entry.event.level().isAtLeast(event.level()) &&
                        (victim == null || !entry.event.level().isAtLeast(victim.event.level()))) victim = entry;
            }
            if (victim == null) break;
            entries.remove(victim);
            bytes -= victim.bytes;
            evictedCount.accept(1);
            evicted = true;
        }
        if (entries.size() >= limit || bytes + size > byteLimit) return OfferResult.DROPPED_INCOMING;
        entries.addLast(new Entry(event, size, now + ttlMs));
        bytes += size;
        return evicted ? OfferResult.EVICTED_LOWER_PRIORITY : OfferResult.ACCEPTED;
    }

    public synchronized List<DiagnosticEvent> drain(int limit) {
        if (limit <= 0) throw new IllegalArgumentException("limit must be positive");
        purge();
        batchDeadline = entries.isEmpty() ? Long.MAX_VALUE : entries.peekFirst().deadline;
        List<DiagnosticEvent> result = new ArrayList<>(Math.min(limit, entries.size()));
        while (!entries.isEmpty() && result.size() < limit) {
            Entry entry = entries.removeFirst();
            bytes -= entry.bytes;
            result.add(entry.event);
        }
        return result;
    }

    private long purge() {
        long now = clock.getAsLong();
        int before = entries.size();
        while (!entries.isEmpty() && entries.peekFirst().deadline <= now)
            bytes -= entries.removeFirst().bytes;
        if (before != entries.size()) expired.accept(before - entries.size());
        return now;
    }

    synchronized long batchDeadline() { return batchDeadline; }
    public synchronized int size() { if (!entries.isEmpty()) purge(); return entries.size(); }
    public synchronized int bytes() { if (!entries.isEmpty()) purge(); return bytes; }
    public synchronized void clear() { entries.clear(); bytes = 0; }

    private static int estimateBytes(DiagnosticEvent event) {
        int size = 96 + event.sourceId().length() + event.code().wireName().length();
        size += length(event.bootScope()) + length(event.appRef()) + length(event.ruleRef()) + length(event.traceRef());
        size += length(event.reason()) + length(event.outcome()) + length(event.authorityId());
        size += length(event.errorCode()) + length(event.phase()) + length(event.status());
        for (String frame : event.frames()) size += frame.length();
        return size;
    }

    private static int length(String value) { return value == null ? 0 : value.length(); }

    private record Entry(DiagnosticEvent event, int bytes, long deadline) {}
}
