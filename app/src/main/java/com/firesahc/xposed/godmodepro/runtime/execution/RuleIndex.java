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
import java.util.function.Function;

/** One validated package snapshot. Host and kind only narrow candidates. */
public final class RuleIndex {
    private record Scope(Rule.Kind kind, String host) {}
    private final Map<Scope, List<Rule>> candidates = new HashMap<>();
    // Each slot points to the first rule providing that evidence (one-based, zero if unshared).
    private record Shared(int[] targets, int[] windows) {}
    private final Map<Scope, Shared> shared = new HashMap<>();
    private record Evidence(Status window, ReferenceMatcher.Summary summary) {}
    private final Map<Scope, List<Rule.ElementSelector>> anchors = new HashMap<>();
    private final Map<Scope, List<Rule.ElementSelector>> layoutAnchors = new HashMap<>();
    private final boolean hasItems;
    private final boolean hasDescendants;
    private final boolean requiresBindingObservation;

    public RuleIndex(String packageName, List<String> snapshot) {
        boolean items = false;
        boolean removals = false;
        boolean descendants = false;
        for (Rule rule : ActiveRules.decodeSnapshot(packageName, snapshot)) {
            Scope key = new Scope(rule.window().kind(), rule.window().host());
            descendants |= rule.hasDescendantConditions();
            if (rule instanceof ElementRule element) {
                items |= element.item() != null;
                removals |= element.operation() instanceof Rule.Remove;
                if (element.operation() instanceof Rule.Remove remove && !remove.invisible())
                    anchors.computeIfAbsent(key, ignored -> new ArrayList<>()).add(element.conditions().self());
                else if (layoutChange(element.operation())) {
                    var anchor = element.conditions().self();
                    if (anchor.viewClass() != null || anchor.resource() != null || anchor.parentClass() != null) {
                        var list = layoutAnchors.computeIfAbsent(key, ignored -> new ArrayList<>());
                        if (!list.contains(anchor)) list.add(anchor);
                    }
                }
            }
            candidates.computeIfAbsent(key, ignored -> new ArrayList<>()).add(rule);
        }
        hasItems = items;
        hasDescendants = descendants;
        candidates.forEach(this::indexRepeatedSelectors);
        anchors.replaceAll((key, list) -> Collections.unmodifiableList(list));
        layoutAnchors.replaceAll((key, list) -> Collections.unmodifiableList(list));
        // INVISIBLE needs same-value host write and rebind protection without early scans.
        requiresBindingObservation = items || descendants || removals || hasEarlyCandidates();
    }

    /** Preserve rule order for diagnostics. Only repeated selectors need snapshot-local slots. */
    private void indexRepeatedSelectors(Scope scope, List<Rule> rules) {
        if (rules.size() < 2) return;
        Map<Rule.ElementTargetSelector, Integer> first = new HashMap<>();
        Map<Rule.WindowSelector, Integer> firstWindow = new HashMap<>();
        int[] targets = null, windows = null;
        for (int i = 0; i < rules.size(); i++) {
            // Evaluate dismissal candidates independently of element result sharing.
            if (!(rules.get(i) instanceof ElementRule element)) continue;
            Integer previous = first.putIfAbsent(element.selector(), i);
            if (previous != null) {
                if (targets == null) targets = new int[rules.size()];
                targets[i] = targets[previous] = previous + 1;
                continue;
            }
            Integer source = firstWindow.putIfAbsent(element.window(), i);
            if (source == null) continue;
            if (windows == null) windows = new int[rules.size()];
            windows[i] = windows[source] = source + 1;
        }
        if (targets != null || windows != null) shared.put(scope, new Shared(targets, windows));
    }

    public boolean hasCollapseRules() { return !anchors.isEmpty(); }

    public static boolean layoutChange(Rule.ElementOperation op) {
        return op instanceof Rule.Modify m && (m.width() != null || m.height() != null
                || m.textSize() != null || m.text() != null);
    }

    public boolean hasEarlyCandidates() { return hasCollapseRules() || !layoutAnchors.isEmpty(); }

    public List<Rule.ElementSelector> layoutAnchors(Rule.Kind kind, String host) {
        return layoutAnchors.getOrDefault(new Scope(kind, host), List.of());
    }

    /** Necessary conditions only. Item-root rules also need their anchor in the new subtree. */
    public List<Rule.ElementSelector> collapseAnchors(Rule.Kind kind, String host) {
        return anchors.getOrDefault(new Scope(kind, host), List.of());
    }

    public boolean hasItems() { return hasItems; }
    public boolean hasDescendants() { return hasDescendants; }

    /** Unique selectors can affect a recycled row without requiring any feed metadata. */
    public boolean requiresBindingObservation() { return requiresBindingObservation; }

    public boolean watches(Rule.Kind kind, String host) {
        return candidates.containsKey(new Scope(kind, host));
    }

    /** Preserve element contributions even when a dismissal might supersede them. */
    public record Plan(Set<String> closeRuleIds, Map<String, List<Integer>> targets,
                       Set<String> incomplete, List<Integer> previewTargets,
                       int previewEvidenceCount, int previewAmbiguousGroups,
                       Map<String, Rule.ElementOperation> operations, List<Integer> previewAnchors) {
        public Plan(Set<String> closeRuleIds, Map<String, List<Integer>> targets, Set<String> incomplete,
                    List<Integer> previewTargets, int previewEvidenceCount, int previewAmbiguousGroups,
                    Map<String, Rule.ElementOperation> operations) {
            this(closeRuleIds, targets, incomplete, previewTargets, previewEvidenceCount,
                    previewAmbiguousGroups, operations, List.of());
        }
        Plan(Set<String> closeRuleIds, Map<String, List<Integer>> targets, Set<String> incomplete,
             List<Integer> previewTargets) {
            this(closeRuleIds, targets, incomplete, previewTargets, previewTargets.size(), 0, Map.of());
        }

        public Plan(Set<String> closeRuleIds, Map<String, List<Integer>> targets, Set<String> incomplete,
                    List<Integer> previewTargets, int previewEvidenceCount, int previewAmbiguousGroups) {
            this(closeRuleIds, targets, incomplete, previewTargets, previewEvidenceCount,
                    previewAmbiguousGroups, Map.of());
        }

        public boolean closeMatched() { return !closeRuleIds.isEmpty(); }

        public boolean confirms(Set<String> previous) {
            return !Collections.disjoint(closeRuleIds, previous);
        }

        public Plan {
            closeRuleIds = Set.copyOf(closeRuleIds);
            previewAnchors = List.copyOf(previewAnchors);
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
        var matcher = new IndexedMatcher(snapshot);
        return evaluate(snapshot, preview, matches, matcher::evaluate, matcher::matchElement);
    }

    Plan evaluate(WindowSnapshot snapshot, ElementRule preview, List<Match> matches,
                  Function<Rule, ReferenceMatcher.Result> matcher,
                  Function<Rule.ElementTargetSelector, ReferenceMatcher.Summary> matchElement) {
        if (preview != null) ActiveRules.validate(preview);
        ReferenceMatcher.Summary temporary = null;
        Set<String> close = null;
        Map<String, List<Integer>> targets = new HashMap<>();
        Map<String, Rule.ElementOperation> operations = new HashMap<>();
        Set<String> incomplete = new HashSet<>();
        Scope key = new Scope(snapshot.kind(), snapshot.host());
        var rules = candidates.getOrDefault(key, List.of());
        Shared slots = shared.get(key);
        Evidence[] cache = slots == null ? null : new Evidence[rules.size()];
        for (int i = 0; i < rules.size(); i++) {
            Rule rule = rules.get(i);
            int targetSlot = slots == null || slots.targets == null ? -1 : slots.targets[i] - 1;
            int windowSlot = slots == null || slots.windows == null ? -1 : slots.windows[i] - 1;
            Status window;
            ReferenceMatcher.Summary summary;
            if (targetSlot >= 0 && targetSlot < i) {
                window = cache[targetSlot].window;
                summary = cache[targetSlot].summary;
            } else if (windowSlot >= 0 && windowSlot < i) {
                Evidence prior = cache[windowSlot];
                window = prior.window;
                // A failed L1 yields the same empty summary (including INCOMPLETE) for all targets.
                summary = window == Status.MATCHED
                        ? matchElement.apply(((ElementRule) rule).selector()) : prior.summary;
            } else {
                var result = matcher.apply(rule);
                window = result.window();
                summary = rule instanceof ElementRule ? result.summary() : null;
            }
            if (targetSlot == i || windowSlot == i) cache[i] = new Evidence(window, summary);
            if (rule instanceof Rule.WindowRule) {
                if (window == Status.MATCHED) {
                    if (close == null) close = new HashSet<>();
                    close.add(rule.id());
                }
            } else {
                var element = (ElementRule) rule;
                if (preview != null && temporary == null && preview.packageName().equals(element.packageName())
                        && preview.selector().equals(element.selector())) temporary = summary;
                // An incomplete item cannot extend stale effects from another group. Release it
                // immediately, while continuing to use the fully observed sibling groups.
                if (summary.incomplete() && element.item() == null) incomplete.add(rule.id());
                if (!summary.targets().isEmpty()) {
                    targets.put(rule.id(), summary.targets());
                    operations.put(rule.id(), element.operation());
                }
            }
            if (matches != null && matches.size() < 48)
                matches.add(describe(rule, snapshot, window, summary));
        }
        if (close == null) close = Set.of();
        if (preview == null) return new Plan(close, targets, incomplete, List.of(),
                0, 0, operations);
        if (temporary == null) temporary = matcher.apply(preview).summary();
        // A preview must describe the whole observed scope, even when the remaining
        // confirmed rows happen to have the same identities as the previous preview.
        return new Plan(close, targets, incomplete, temporary.incomplete() ? List.of() : temporary.targets(),
                temporary.evidenceCount(), temporary.ambiguousGroups(), operations, temporary.mappedAnchors());
    }
}
