package com.firesahc.xposed.godmodepro.diagnostics.store;

import java.util.ArrayDeque;
import java.util.Deque;

final class BoundedPartitionQueue {
    private final int capacity;
    private final Deque<DiagnosticEvent> events = new ArrayDeque<>();
    private long dropped;

    BoundedPartitionQueue(int capacity) { this.capacity = capacity; }

    synchronized boolean offer(DiagnosticEvent event) {
        if (events.size() < capacity) {
            events.addLast(event);
            return true;
        }
        int incomingPriority = event.level().ordinal();
        DiagnosticEvent candidate = null;
        for (DiagnosticEvent current : events) {
            if (current.level().ordinal() < incomingPriority) {
                candidate = current;
                incomingPriority = current.level().ordinal();
            }
        }
        if (candidate == null) {
            dropped++;
            return false;
        }
        events.remove(candidate);
        events.addLast(event);
        dropped++;
        return true;
    }

    synchronized DiagnosticEvent poll() { return events.pollFirst(); }
    synchronized Deque<DiagnosticEvent> drain() {
        Deque<DiagnosticEvent> batch = new ArrayDeque<>(events);
        events.clear();
        return batch;
    }
    synchronized int size() { return events.size(); }
    synchronized long dropped() { return dropped; }
}
