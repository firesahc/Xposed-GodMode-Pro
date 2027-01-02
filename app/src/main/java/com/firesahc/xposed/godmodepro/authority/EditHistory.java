package com.firesahc.xposed.godmodepro.authority;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** One history per grant. Retrying an undo must not remove a second rule. */
final class EditHistory {
    record Mutation(String request, String add, String remove) {}
    // One worker owns both sends of a single immutable mutation.
    final class Attempt {
        final Mutation change;
        private int outstanding;

        Attempt(Mutation change) { this.change = change; }

        void admit(boolean authorized) {
            if (!authorized) throw new SecurityException();
            outstanding++;
        }

        void reject() { outstanding--; }

        boolean uncertain() { return outstanding > 0; }

        void abandon() {
            if (!uncertain()) return;
            undo.clear();
            unresolved.add(change.request());
        }

        void confirm(boolean stillOwned, String affected) {
            if (stillOwned) accept(change, affected);
            outstanding = 0;
        }
    }

    private final Set<String> unresolved = new HashSet<>();
    private final ArrayDeque<String> undo = new ArrayDeque<>();
    private final Map<String, Mutation> requests = new HashMap<>();

    // A stale "undo last" command must never fall through to a different rule.
    void forget(Set<String> changedRuleIds) {
        // Keep request receipts so replay cannot undo a later save or restore a forgotten entry.
        if (undo.stream().anyMatch(changedRuleIds::contains)) undo.clear();
    }

    boolean canUndo() { return !undo.isEmpty(); }
    Mutation prepare(String request, String add) {
        if (unresolved.contains(request)) throw new IllegalStateException("Cannot reuse unconfirmed request");
        Mutation previous = requests.get(request);
        if (previous != null) {
            if (!Objects.equals(previous.add(), add)) throw new IllegalArgumentException();
            return previous;
        }
        if (add == null && !canUndo()) throw new IllegalStateException("No undo entry");
        return new Mutation(request, add, add == null ? undo.peek() : null);
    }
    boolean committed(String id) { return requests.containsKey(id); }
    void accept(Mutation change, String affected) {
        if (committed(change.request())) return;
        if (change.remove() != null) {
            if (!change.remove().equals(affected) || !affected.equals(undo.peek()))
                throw new IllegalStateException("Undo target changed");
            undo.pop();
        } else undo.push(affected);
        requests.put(change.request(), change);
    }
}
