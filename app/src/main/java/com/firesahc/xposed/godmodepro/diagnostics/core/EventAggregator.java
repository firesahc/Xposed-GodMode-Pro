package com.firesahc.xposed.godmodepro.diagnostics.core;

import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticEvent;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

public final class EventAggregator {
    public enum Decision { EMIT, SUPPRESS }

    private final int maxKeys;
    private final long quietNanos;
    private final LinkedHashMap<Key, State> states = new LinkedHashMap<>();

    public EventAggregator(int maxKeys, long quietNanos) {
        if (maxKeys <= 0 || quietNanos < 0) throw new IllegalArgumentException("invalid aggregation limits");
        this.maxKeys = maxKeys;
        this.quietNanos = quietNanos;
    }

    public synchronized Result record(DiagnosticEvent event, long nowNanos) {
        if (event == null || nowNanos < 0) throw new IllegalArgumentException("event and time are required");
        Key key = new Key(event);
        State state = states.get(key);
        if (state == null) {
            boolean evicted = false;
            if (states.size() >= maxKeys) {
                Iterator<Map.Entry<Key, State>> iterator = states.entrySet().iterator();
                iterator.next();
                iterator.remove();
                evicted = true;
            }
            state = new State(event, nowNanos, nowNanos, 0);
            states.put(key, state);
            return new Result(Decision.EMIT, event, evicted ? 1 : 0);
        }
        boolean changed = !sameState(state.event, event);
        state.count++;
        state.lastNanos = nowNanos;
        state.event = event;
        if (changed || quietNanos == 0 || nowNanos - state.lastEmittedNanos >= quietNanos) {
            state.lastEmittedNanos = nowNanos;
            DiagnosticEvent summary = event.toBuilder()
                    .count(state.count)
                    .firstNs(state.firstNanos)
                    .lastNs(state.lastNanos)
                    .build();
            state.count = 0;
            state.firstNanos = nowNanos;
            return new Result(Decision.EMIT, summary, 0);
        }
        return new Result(Decision.SUPPRESS, null, 0);
    }

    public synchronized int size() { return states.size(); }
    public synchronized void clear() { states.clear(); }

    private static boolean sameState(DiagnosticEvent left, DiagnosticEvent right) {
        return equals(left.outcome(), right.outcome()) && equals(left.reason(), right.reason())
                && equals(left.status(), right.status());
    }

    private static boolean equals(Object left, Object right) { return left == null ? right == null : left.equals(right); }

    public record Result(Decision decision, DiagnosticEvent event, long suppressedCount) {}

    private static final class State {
        private DiagnosticEvent event;
        private long firstNanos;
        private long lastNanos;
        private long lastEmittedNanos;
        private long count;

        private State(DiagnosticEvent event, long firstNanos, long lastNanos, long count) {
            this.event = event;
            this.firstNanos = firstNanos;
            this.lastNanos = lastNanos;
            this.lastEmittedNanos = firstNanos;
            this.count = count;
        }
    }

    private record Key(String code, String appRef, String ruleRef, String reason, String outcome, String status,
                       String errorCode, Long revision, Long windowSeq) {
        private Key(DiagnosticEvent event) {
            this(event.code().wireName(), event.appRef(), event.ruleRef(), event.reason(), event.outcome(),
                    event.status(), event.errorCode(), event.revision(), event.windowSeq());
        }
    }
}
