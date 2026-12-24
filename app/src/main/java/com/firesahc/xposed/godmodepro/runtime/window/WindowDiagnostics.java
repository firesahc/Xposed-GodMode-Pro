package com.firesahc.xposed.godmodepro.runtime.window;

import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticCodes.Code;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticLevel;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticRole;
import com.firesahc.xposed.godmodepro.diagnostics.core.DiagnosticRuntime;
import com.firesahc.xposed.godmodepro.runtime.execution.RuleIndex;
import com.firesahc.xposed.godmodepro.runtime.execution.VisibilityLedger;
import com.firesahc.xposed.godmodepro.runtime.execution.VisibilityLedger.Change;
import com.firesahc.xposed.godmodepro.runtime.matching.ReferenceMatcher.Status;

import java.util.HashMap;
import java.util.Map;

/** Main-thread state only. Never retain views, snapshots or selectors in diagnostic callbacks. */
final class WindowDiagnostics {
    private static final Change[] CHANGES = Change.values();
    private final long id;
    private final Map<String, Last> rules = new HashMap<>();
    private final long[] pending = new long[CHANGES.length];
    private final long[] sent = new long[CHANGES.length];
    private long rounds, totalUs, started, lastRebind, rebinds;
    enum Failure { INSPECTION_FAILED, CLOSE_FAILED, EVALUATION_FAILED }
    private final long[] failures = new long[Failure.values().length];

    WindowDiagnostics(long id) { this.id = id; }

    static void lifecycle(Code code, WindowSession session) {
        long seq = session.id();
        String kind = session.kind().name();
        DiagnosticRuntime.emit(code, DiagnosticLevel.INFO, DiagnosticRole.TARGET, null,
                b -> b.windowSeq(seq).status(kind));
    }

    static final class Last {
        // Two slots keep alternating layouts quiet without allocating keys on every frame.
        private final RuleIndex.Match[] states = new RuleIndex.Match[2];
        private final long[] times = new long[2];

        boolean changed(RuleIndex.Match match, long now) {
            int slot = 0;
            for (int i = 0; i < states.length; i++) {
                RuleIndex.Match previous = states[i];
                if (previous == null || now - times[i] >= 10_000_000_000L) {
                    slot = i;
                } else if (previous.window() == match.window() && previous.reason() == match.reason()
                        && previous.element() == match.element()) return false;
                else if (times[i] < times[slot]) slot = i;
            }
            states[slot] = match;
            times[slot] = now;
            return true;
        }
    }

    void resetRules() { rules.clear(); }

    void evaluated(long start, RuleIndex.Detail detail) {
        long now = System.nanoTime();
        long us = (now - start) / 1000;
        if (rounds++ == 0) started = start;
        totalUs += us;
        if (now - started >= 60_000_000_000L) summary();
        if (detail == null) return;
        long seq = id;
        for (RuleIndex.Match match : detail.matches()) {
            Last last = rules.computeIfAbsent(match.id(), ignored -> new Last());
            if (!last.changed(match, now)) continue;
            long candidates = detail.candidates();
            DiagnosticRuntime.emit(Code.MATCH_WINDOW, DiagnosticLevel.DEBUG, DiagnosticRole.TARGET, null,
                    b -> b.windowSeq(seq).ruleRef(match.id()).status(match.window().name())
                            .reason(match.reason().name()).count(candidates).durationUs(us));
            if (match.element() != null) {
                DiagnosticRuntime.emit(Code.MATCH_ELEMENT, DiagnosticLevel.DEBUG, DiagnosticRole.TARGET, null,
                        b -> b.windowSeq(seq).ruleRef(match.id()).status(match.element().name())
                                .reason("ELEMENT_SELECTOR").count((long) match.candidates()));
            }
        }
    }

    void summary() {
        if (rounds == 0) return;
        long seq = id, count = rounds, us = totalUs;
        rounds = totalUs = 0;
        DiagnosticRuntime.emit(Code.MATCH_WINDOW, DiagnosticLevel.INFO, DiagnosticRole.TARGET, null,
                b -> b.windowSeq(seq).phase("EVALUATION").count(count).durationUs(us));
    }

    void failure(Failure reason) {
        long now = System.nanoTime();
        int i = reason.ordinal();
        if (failures[i] != 0 && now - failures[i] < 10_000_000_000L) return;
        failures[i] = now;
        long seq = id;
        DiagnosticRuntime.emit(Code.MATCH_WINDOW, DiagnosticLevel.WARN, DiagnosticRole.TARGET, null,
                b -> b.windowSeq(seq).status(Status.UNAVAILABLE.name()).reason(reason.name()));
    }

    void rebind() {
        if (!DiagnosticRuntime.detailed()) return;
        rebinds++;
        long now = System.nanoTime();
        if (lastRebind != 0 && now - lastRebind < 10_000_000_000L) return;
        lastRebind = now;
        long seq = id, count = rebinds;
        rebinds = 0;
        DiagnosticRuntime.emit(Code.ITEM_REBIND, DiagnosticLevel.DEBUG, DiagnosticRole.TARGET, null,
                b -> b.windowSeq(seq).count(count));
    }

    void effects(VisibilityLedger<?> ledger, boolean flush) {
        long now = System.nanoTime();
        for (Change change : CHANGES) {
            int i = change.ordinal();
            pending[i] += ledger.drain(change);
            if (pending[i] == 0 || (!flush && sent[i] != 0 && now - sent[i] < 10_000_000_000L)) continue;
            long seq = id, count = pending[i];
            pending[i] = 0;
            sent[i] = now;
            Code code = switch (change) {
                case HOST_WRITE -> Code.OWNERSHIP_LOST;
                case RESTORED, RESTORE_REQUESTED, RESTORE_FAILED -> Code.EFFECT_RESTORE;
                default -> Code.EFFECT_APPLY;
            };
            DiagnosticLevel level = change == Change.APPLY_FAILED || change == Change.RESTORE_FAILED
                    ? DiagnosticLevel.WARN : code.minimumLevel();
            DiagnosticRuntime.emit(code, level, DiagnosticRole.TARGET, null,
                    b -> b.windowSeq(seq).outcome(change.name()).count(count));
        }
    }
}
