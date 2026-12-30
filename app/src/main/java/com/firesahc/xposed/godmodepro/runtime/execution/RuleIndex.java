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
    private final Map<Scope, List<Rule.ElementSelector>> anchors = new HashMap<>();
    private final boolean hasItems;
    private final boolean requiresBindingObservation;

    public RuleIndex(String packageName, List<String> snapshot) {
        boolean items = false;
        for (Rule rule : ActiveRules.decodeSnapshot(packageName, snapshot)) {
            Scope key = new Scope(rule.window().kind(), rule.window().host());
            if (rule instanceof ElementRule element) {
                items |= element.item() != null;
                if (element.operation() instanceof Rule.Remove remove && !remove.invisible())
                    anchors.computeIfAbsent(key, ignored -> new ArrayList<>()).add(element.element());
            }
            candidates.computeIfAbsent(key, ignored -> new ArrayList<>()).add(rule);
        }
        hasItems = items;
        anchors.replaceAll((key, list) -> Collections.unmodifiableList(list));
        requiresBindingObservation = items || hasCollapseRules();
    }

    public boolean hasCollapseRules() { return !anchors.isEmpty(); }

    /** Necessary conditions only. Item-root rules also need their anchor in the new subtree. */
    public List<Rule.ElementSelector> collapseAnchors(Rule.Kind kind, String host) {
        return anchors.getOrDefault(new Scope(kind, host), List.of());
    }

    public boolean hasItems() { return hasItems; }

    /** Unique selectors can collapse a recycled row without requiring any feed metadata. */
    public boolean requiresBindingObservation() { return requiresBindingObservation; }

    public boolean watches(Rule.Kind kind, String host) {
        return candidates.containsKey(new Scope(kind, host));
    }

    /** Preserve element contributions even when a dismissal might supersede them. */
    public record Plan(boolean closeMatched, Map<String, List<Integer>> targets,
                       Set<String> incomplete, List<Integer> previewTargets,
                       int previewEvidenceCount, int previewAmbiguousGroups,
                       Map<String, Rule.ElementOperation> operations) {
        Plan(boolean closeMatched, Map<String, List<Integer>> targets, Set<String> incomplete,
             List<Integer> previewTargets) {
            this(closeMatched, targets, incomplete, previewTargets, previewTargets.size(), 0, Map.of());
        }

        public Plan(boolean closeMatched, Map<String, List<Integer>> targets, Set<String> incomplete,
                    List<Integer> previewTargets, int previewEvidenceCount, int previewAmbiguousGroups) {
            this(closeMatched, targets, incomplete, previewTargets, previewEvidenceCount,
                    previewAmbiguousGroups, Map.of());
        }

        public Plan {
            targets = Collections.unmodifiableMap(new HashMap<>(targets));
            incomplete = Collections.unmodifiableSet(new HashSet<>(incomplete));
            operations = Collections.unmodifiableMap(new HashMap<>(operations));
        }
    }

    public Plan evaluate(WindowSnapshot snapshot, ElementRule preview) {
        return evaluate(snapshot, preview, null);
    }

    public enum Reason { WINDOW_SELECTOR, TREE_INCOMPLETE, TITLE_PENDING, KIND_UNKNOWN }
    public record Match(String id, Status window, Reason reason, Status element, int candidates) {}
    public record Detail(Plan plan, int candidates, List<Match> matches) {}

    public Detail evaluateDetailed(WindowSnapshot snapshot, ElementRule preview) {
        List<Match> matches = new ArrayList<>();
        Plan plan = evaluate(snapshot, preview, matches);
        int count = candidates.getOrDefault(new Scope(snapshot.kind(), snapshot.host()), List.of()).size();
        return new Detail(plan, count, Collections.unmodifiableList(matches));
    }

    private static Match describe(Rule rule, WindowSnapshot snapshot, Status window,
                                  ReferenceMatcher.Summary summary) {
        Reason reason = Reason.WINDOW_SELECTOR;
        if (window == Status.UNAVAILABLE) reason = Reason.KIND_UNKNOWN;
        else if (window == Status.INCOMPLETE && !snapshot.complete()) reason = Reason.TREE_INCOMPLETE;
        else if (window == Status.INCOMPLETE && snapshot.title() == null
                && (rule instanceof Rule.WindowRule || rule.window().title() != null)) reason = Reason.TITLE_PENDING;
        if (window != Status.MATCHED || summary == null) return new Match(rule.id(), window, reason, null, 0);
        Status element = !summary.targets().isEmpty() ? Status.MATCHED
                : summary.incomplete() ? Status.INCOMPLETE
                : (summary.containerAmbiguous() || summary.ambiguousGroups() > 0) ? Status.AMBIGUOUS : Status.NOT_MATCHED;
        return new Match(rule.id(), window, reason, element, summary.evidenceCount());
    }

    private Plan evaluate(WindowSnapshot snapshot, ElementRule preview, List<Match> matches) {
        IndexedMatcher matcher = new IndexedMatcher(snapshot);
        boolean close = false;
        Map<String, List<Integer>> targets = new HashMap<>();
        Map<String, Rule.ElementOperation> operations = new HashMap<>();
        Set<String> incomplete = new HashSet<>();
        Scope key = new Scope(snapshot.kind(), snapshot.host());
        for (Rule rule : candidates.getOrDefault(key, List.of())) {
            ReferenceMatcher.Result result = matcher.evaluate(rule);
            ReferenceMatcher.Summary summary = null;
            if (rule instanceof Rule.WindowRule) {
                close |= result.window() == Status.MATCHED;
            } else {
                summary = result.summary();
                // An incomplete item cannot extend stale effects from another group. Release it
                // immediately, while continuing to use the fully observed sibling groups.
                if (summary.incomplete() && ((ElementRule) rule).item() == null) incomplete.add(rule.id());
                if (!summary.targets().isEmpty()) {
                    targets.put(rule.id(), summary.targets());
                    operations.put(rule.id(), ((ElementRule) rule).operation());
                }
            }
            if (matches != null && matches.size() < 48)
                matches.add(describe(rule, snapshot, result.window(), summary));
        }
        if (preview == null) return new Plan(close, targets, incomplete, List.of(),
                0, 0, operations);
        ReferenceMatcher.Summary temporary = matcher.evaluate(ActiveRules.validate(preview)).summary();
        // A preview must describe the whole observed scope, even when the remaining
        // confirmed rows happen to have the same identities as the previous preview.
        return new Plan(close, targets, incomplete, temporary.incomplete() ? List.of() : temporary.targets(),
                temporary.evidenceCount(), temporary.ambiguousGroups(), operations);
    }
}
