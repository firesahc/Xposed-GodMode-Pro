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
                       Set<String> incomplete, List<Integer> previewTargets) {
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
            } else if (result.window() == Status.INCOMPLETE
                    || result.window() == Status.MATCHED && result.groups().get(0).status() == Status.INCOMPLETE) {
                incomplete.add(rule.id());
            } else {
                List<Integer> hits = targets(result);
                if (!hits.isEmpty()) targets.put(rule.id(), hits);
            }
        }
        List<Integer> temporary = preview == null ? List.of() : targets(matcher.evaluate(preview));
        return new Plan(close, targets, incomplete, temporary);
    }

    private static List<Integer> targets(ReferenceMatcher.Result result) {
        if (result.window() != Status.MATCHED || result.groups().size() != 1) return List.of();
        ReferenceMatcher.Group group = result.groups().get(0);
        return group.status() == Status.MATCHED ? group.targets() : List.of();
    }
}
