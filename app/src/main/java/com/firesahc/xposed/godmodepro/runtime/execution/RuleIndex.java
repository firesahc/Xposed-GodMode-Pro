package com.firesahc.xposed.godmodepro.runtime.execution;

import com.firesahc.xposed.godmodepro.rule.ActiveRules;
import com.firesahc.xposed.godmodepro.rule.Rule;
import com.firesahc.xposed.godmodepro.rule.Rule.ElementRule;
import com.firesahc.xposed.godmodepro.runtime.matching.IndexedMatcher;
import com.firesahc.xposed.godmodepro.runtime.matching.ReferenceMatcher;
import com.firesahc.xposed.godmodepro.runtime.matching.ReferenceMatcher.Status;
import com.firesahc.xposed.godmodepro.runtime.observation.WindowSnapshot;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** One validated package snapshot. Host and kind only narrow candidates. */
public final class RuleIndex {
    private record Scope(Rule.Kind kind, String host) {}
    private final Map<Scope, List<Rule>> candidates = new HashMap<>();

    public RuleIndex(String packageName, List<String> snapshot) {
        for (Rule rule : ActiveRules.decodeSnapshot(packageName, snapshot)) {
            Scope key = new Scope(rule.window().kind(), rule.window().host());
            candidates.computeIfAbsent(key, ignored -> new ArrayList<>()).add(rule);
        }
    }

    public boolean watches(Rule.Kind kind, String host) {
        return candidates.containsKey(new Scope(kind, host));
    }

    /** Preserve element contributions even when a dismissal might supersede them. */
    public record Plan(boolean closeMatched, Map<String, List<Integer>> targets,
                       Set<String> incomplete, List<Integer> previewTargets,
                       int previewEvidenceCount, int previewAmbiguousGroups) {
        Plan(boolean closeMatched, Map<String, List<Integer>> targets, Set<String> incomplete,
             List<Integer> previewTargets) {
            this(closeMatched, targets, incomplete, previewTargets, previewTargets.size(), 0);
        }

        public Plan {
            targets = Collections.unmodifiableMap(new HashMap<>(targets));
            incomplete = Collections.unmodifiableSet(new HashSet<>(incomplete));
        }
    }

    public Plan evaluate(WindowSnapshot snapshot, ElementRule preview) {
        IndexedMatcher matcher = new IndexedMatcher(snapshot);
        boolean close = false;
        Map<String, List<Integer>> targets = new HashMap<>();
        Set<String> incomplete = new HashSet<>();
        Scope key = new Scope(snapshot.kind(), snapshot.host());
        for (Rule rule : candidates.getOrDefault(key, List.of())) {
            ReferenceMatcher.Result result = matcher.evaluate(rule);
            if (rule instanceof Rule.WindowRule) {
                close |= result.window() == Status.MATCHED;
            } else {
                ReferenceMatcher.Summary summary = result.summary();
                // An incomplete item cannot extend stale effects from another group. Release it
                // immediately, while continuing to use the fully observed sibling groups.
                if (summary.incomplete() && ((ElementRule) rule).item() == null) incomplete.add(rule.id());
                if (!summary.targets().isEmpty()) targets.put(rule.id(), summary.targets());
            }
        }
        if (preview == null) return new Plan(close, targets, incomplete, List.of());
        ReferenceMatcher.Summary temporary = matcher.evaluate(ActiveRules.validate(preview)).summary();
        return new Plan(close, targets, incomplete, temporary.targets(),
                temporary.evidenceCount(), temporary.ambiguousGroups());
    }
}
