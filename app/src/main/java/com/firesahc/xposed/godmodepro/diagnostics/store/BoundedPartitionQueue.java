package com.firesahc.xposed.godmodepro.diagnostics.store;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;

final class BoundedPartitionQueue {
    private record Entry(DiagnosticLevel level, byte[] line, DiagnosticEvent original, long queuedNs) {}
    private final int capacity, byteLimit;
    private final Deque<Entry> events = new ArrayDeque<>();
    private int bytes, frozen;
    private boolean writing, retireHead;
    private long dropped;

    BoundedPartitionQueue(int capacity) { this(capacity, Integer.MAX_VALUE); }

    BoundedPartitionQueue(int capacity, int byteLimit) {
        this.capacity = capacity;
        this.byteLimit = byteLimit;
    }

    boolean offer(DiagnosticEvent event) {
        return offer(event.level(), event.toJsonLine().getBytes(StandardCharsets.UTF_8), event);
    }

    // The writer retains only encoded lines and fixed metadata.
    synchronized boolean offer(DiagnosticLevel level, byte[] line, DiagnosticEvent original) {
        int available = byteLimit - bytes;
        int slots = capacity - events.size();
        if (slots <= 0 || available < line.length) {
            // Plan all evictions before mutating. Never sacrifice a partial set for a rejected line.
            Deque<Entry> victims = new ArrayDeque<>();
            int pinned = Math.max(frozen, writing ? 1 : 0);
            outer: for (DiagnosticLevel priority : DiagnosticLevel.values()) {
                if (priority.ordinal() >= level.ordinal()) break;
                int index = 0;
                for (Entry entry : events) {
                    if (index++ < pinned || entry.level != priority) continue;
                    victims.add(entry);
                    available += entry.line.length;
                    if (++slots > 0 && available >= line.length) break outer;
                }
            }
            if (slots <= 0 || available < line.length) {
                dropped++;
                return false;
            }
            for (Entry victim : victims) {
                events.remove(victim);
                bytes -= victim.line.length;
                dropped++;
            }
        }
        events.addLast(new Entry(level, line, original, System.nanoTime()));
        bytes += line.length;
        return true;
    }

    synchronized void freeze() { frozen = events.size(); }
    synchronized void thaw() { frozen = 0; }
    synchronized boolean hasFrozen() { return frozen > 0; }

    synchronized byte[] beginWrite() {
        while (!events.isEmpty() && System.nanoTime() - events.getFirst().queuedNs >= 300_000_000_000L) {
            poll();
            dropped++;
        }
        if (events.isEmpty()) return null;
        writing = true;
        return events.getFirst().line;
    }

    synchronized void finishWrite(boolean success) {
        writing = false;
        if (success || retireHead) poll();
        if (!success && retireHead) dropped++;
        retireHead = false;
    }

    synchronized void discardWaiting() {
        retireHead = writing;
        while (events.size() > (writing ? 1 : 0)) {
            bytes -= events.removeLast().line.length;
            dropped++;
        }
        frozen = Math.min(frozen, events.size());
    }

    synchronized DiagnosticEvent poll() {
        Entry entry = events.pollFirst();
        if (entry == null) return null;
        if (frozen > 0) frozen--;
        bytes -= entry.line.length;
        return entry.original;
    }

    synchronized Deque<DiagnosticEvent> drain() {
        Deque<DiagnosticEvent> batch = new ArrayDeque<>();
        while (!events.isEmpty()) {
            DiagnosticEvent event = poll();
            if (event != null) batch.add(event);
        }
        return batch;
    }

    synchronized int size() { return events.size(); }
    synchronized long dropped() { return dropped; }
}
