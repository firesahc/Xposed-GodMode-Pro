package com.firesahc.xposed.godmodepro.authority;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** One history per grant. Retrying an undo must not remove a second rule. */
final class EditHistory {
    record Mutation(String request, String add, String remove) {}
    private final ArrayDeque<String> undo = new ArrayDeque<>();
    private final Map<String, Mutation> requests = new HashMap<>();

    // A stale "undo last" command must never fall through to a different rule.
    void forget(Set<String> changedRuleIds) {
        // Keep request receipts so replay cannot undo a later save or restore a forgotten entry.
        if (undo.stream().anyMatch(changedRuleIds::contains)) undo.clear();
    }

    boolean canUndo() { return !undo.isEmpty(); }
    Mutation prepare(String request, String add) {
        Mutation previous = requests.get(request);
        if (previous != null) {
            if (!Objects.equals(previous.add(), add)) throw new IllegalArgumentException();
            return previous;
        }
        if (add == null && !canUndo()) throw new IllegalStateException("没有可撤销的规则");
        return new Mutation(request, add, add == null ? undo.peek() : null);
    }
    boolean committed(String id) { return requests.containsKey(id); }
    void accept(Mutation change, String affected) {
        if (committed(change.request())) return;
        if (change.remove() != null) {
            if (!change.remove().equals(affected) || !affected.equals(undo.peek()))
                throw new IllegalStateException("撤销目标已变化");
            undo.pop();
        } else undo.push(affected);
        requests.put(change.request(), change);
    }
}
