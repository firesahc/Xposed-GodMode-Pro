package com.firesahc.xposed.godmodepro.runtime.execution;

import com.firesahc.xposed.godmodepro.rule.ActiveRules;
import com.firesahc.xposed.godmodepro.rule.Rule;
import com.firesahc.xposed.godmodepro.rule.Rule.ElementRule;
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
    public record Plan(boolean closeMatched, Map<String, Integer> targets,
                       Set<String> incomplete, Integer previewTarget) {
        public Plan {
            targets = Collections.unmodifiableMap(new HashMap<>(targets));
            incomplete = Collections.unmodifiableSet(new HashSet<>(incomplete));
        }
    }

    public Plan evaluate(WindowSnapshot snapshot, ElementRule preview) {
        boolean close = false;
        Map<String, Integer> targets = new HashMap<>();
        Set<String> incomplete = new HashSet<>();
        Scope key = new Scope(snapshot.kind(), snapshot.host());
        for (Rule rule : candidates.getOrDefault(key, List.of())) {
            ReferenceMatcher.Result result = ReferenceMatcher.evaluate(rule, snapshot);
            if (rule instanceof Rule.WindowRule) {
                close |= result.window() == Status.MATCHED;
            } else if (result.window() == Status.INCOMPLETE
                    || result.window() == Status.MATCHED && result.groups().get(0).status() == Status.INCOMPLETE) {
                incomplete.add(rule.id());
            } else {
                Integer target = unique(result);
                if (target != null) targets.put(rule.id(), target);
            }
        }
        Integer temporary = preview == null ? null : unique(ReferenceMatcher.evaluate(preview, snapshot));
        return new Plan(close, targets, incomplete, temporary);
    }

    private static Integer unique(ReferenceMatcher.Result result) {
        if (result.window() != Status.MATCHED || result.groups().size() != 1) return null;
        ReferenceMatcher.Group group = result.groups().get(0);
        return group.status() == Status.MATCHED && group.targets().size() == 1 ? group.targets().get(0) : null;
    }
}
