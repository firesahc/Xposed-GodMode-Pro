package com.firesahc.xposed.godmodepro.runtime.matching;

import com.firesahc.xposed.godmodepro.rule.Rule;
import com.firesahc.xposed.godmodepro.rule.Rule.ElementTargetSelector;
import com.firesahc.xposed.godmodepro.runtime.observation.WindowSnapshot;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;

/** One observation on the target thread. Both window evidence and targets share the lazy index. */
public final class IndexedMatcher {
    private final WindowSnapshot snapshot;
    private Map<String, List<Integer>> resources;

    public IndexedMatcher(WindowSnapshot snapshot) {
        this.snapshot = snapshot;
    }

    public ReferenceMatcher.Result evaluate(Rule rule) {
        return ReferenceMatcher.evaluate(rule, snapshot, this::visit);
    }

    public ReferenceMatcher.Summary matchElement(ElementTargetSelector selector) {
        return ReferenceMatcher.matchElement(selector, snapshot, this::visit);
    }

    private void visit(String resource, IntConsumer visitor) {
        if (resources == null) {
            resources = new HashMap<>();
            for (int i = 1; i < snapshot.nodes().size(); i++) {
                String name = snapshot.nodes().get(i).resource();
                if (!"".equals(name)) resources.computeIfAbsent(name, key -> new ArrayList<>()).add(i);
            }
        }
        for (int i : resources.getOrDefault(resource, List.of())) visitor.accept(i);
        // An unreadable ID can block uniqueness or ALL unless another condition excludes it.
        for (int i : resources.getOrDefault(null, List.of())) visitor.accept(i);
    }
}
