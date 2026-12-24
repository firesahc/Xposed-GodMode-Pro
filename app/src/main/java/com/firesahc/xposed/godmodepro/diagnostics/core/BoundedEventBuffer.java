package com.firesahc.xposed.godmodepro.diagnostics.core;

import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticEvent;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticLevel;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

public final class BoundedEventBuffer {
    public enum OfferResult { ACCEPTED, DROPPED_INCOMING, EVICTED_LOWER_PRIORITY, REJECTED_TOO_LARGE }

    private final int maxEvents;
    private final int maxBytes;
    private final ArrayDeque<Entry> entries = new ArrayDeque<>();
    private int bytes;

    public BoundedEventBuffer(int maxEvents, int maxBytes) {
        if (maxEvents <= 0 || maxBytes <= 0) throw new IllegalArgumentException("buffer limits must be positive");
        this.maxEvents = maxEvents;
        this.maxBytes = maxBytes;
    }

    public synchronized OfferResult offer(DiagnosticEvent event) {
        if (event == null) throw new IllegalArgumentException("event is required");
        int size = estimateBytes(event);
        if (size > maxBytes) return OfferResult.REJECTED_TOO_LARGE;
        boolean evicted = false;
        while (!entries.isEmpty() && (entries.size() >= maxEvents || bytes + size > maxBytes)) {
            Entry oldest = entries.peekFirst();
            if (oldest.event.level().isAtLeast(event.level())) break;
            entries.removeFirst();
            bytes -= oldest.bytes;
            evicted = true;
        }
        if (entries.size() >= maxEvents || bytes + size > maxBytes) return OfferResult.DROPPED_INCOMING;
        entries.addLast(new Entry(event, size));
        bytes += size;
        return evicted ? OfferResult.EVICTED_LOWER_PRIORITY : OfferResult.ACCEPTED;
    }

    public synchronized List<DiagnosticEvent> drain(int limit) {
        if (limit <= 0) throw new IllegalArgumentException("limit must be positive");
        List<DiagnosticEvent> result = new ArrayList<>(Math.min(limit, entries.size()));
        while (!entries.isEmpty() && result.size() < limit) {
            Entry entry = entries.removeFirst();
            bytes -= entry.bytes;
            result.add(entry.event);
        }
        return result;
    }

    public synchronized int size() { return entries.size(); }
    public synchronized int bytes() { return bytes; }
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

    private record Entry(DiagnosticEvent event, int bytes) {}
}
