package com.firesahc.xposed.godmodepro.runtime.window;

import com.firesahc.xposed.godmodepro.rule.ActiveRules;
import com.firesahc.xposed.godmodepro.rule.Rule;
import com.firesahc.xposed.godmodepro.rule.Rule.*;
import com.firesahc.xposed.godmodepro.runtime.matching.ReferenceMatcher;
import com.firesahc.xposed.godmodepro.runtime.observation.WindowSnapshot;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.firesahc.xposed.godmodepro.runtime.matching.ReferenceMatcher.Status.MATCHED;

/** Drafts must select the same node when evaluated as a saved rule. */
final class RuleCapture {
    private RuleCapture() {}

    static boolean heading(String resource) {
        String name = resource.substring(resource.lastIndexOf('/') + 1);
        return name.equals("alertTitle") || name.equals("title") || name.endsWith("_title");
    }

    static String available(String value) {
        return value == null || value.isEmpty() ? null : value;
    }

    private static TextCondition exact(String value) {
        return available(value) == null ? null : new TextCondition(Mode.EXACT, value);
    }

    static ElementSelectionOptions evidenceOptions(WindowSnapshot.Node node, boolean child) {
        TextCondition label = exact(node.text());
        TextCondition description = child && label != null ? null : exact(node.description());
        return ElementSelectionOptions.unique(label).condition(false, description);
    }

    /** The configured predicate must match this particular instance, even if others match too. */
    static ElementSelector condition(WindowSnapshot snapshot, int index, int root, ElementSelectionOptions options) {
        return condition(snapshot, index, root, options, false);
    }

    static ElementSelector condition(WindowSnapshot snapshot, int index, int root, ElementSelectionOptions options,
                                     boolean hasWindowChild) {
        if (options == null || options.item() || !ReferenceMatcher.within(snapshot, index, root)) return null;
        var node = snapshot.nodes().get(index);
        if (node.viewClass() == null || root == 0 && (node.text() == null || node.description() == null)) return null;
        String resource = available(node.resource());
        if (!hasWindowChild && resource == null && options.text() == null && options.description() == null && !options.path()
                && (root == 0 || !options.parent())) return null;
        String parent = options.parent() ? snapshot.nodes().get(node.parentIndex()).viewClass() : null;
        if (options.parent() && parent == null) return null;
        try {
            var result = new ElementSelector(node.viewClass(), resource, options.text(), options.description(),
                    options.path() ? path(snapshot, index, root) : null, parent);
            return ReferenceMatcher.matchesEvidence(snapshot, index, root, result) ? result : null;
        } catch (IllegalArgumentException unavailable) {
            return null;
        }
    }

    static WindowSelector window(WindowSnapshot snapshot, ElementConditions marker) {
        if (!snapshot.complete() || snapshot.kind() == null || snapshot.host().isEmpty()) return null;
        boolean activity = snapshot.kind() == Kind.ACTIVITY;
        String heading = snapshot.title();
        if (!activity && (heading == null || !heading.isEmpty() && Rule.placeholder(heading))) return null;
        return new WindowSelector(snapshot.kind(), snapshot.host(), activity ? null : snapshot.owner(),
                activity ? null : exact(heading), null, marker);
    }

    static Rule close(WindowSnapshot snapshot, ElementConditions marker) {
        WindowSelector w = window(snapshot, marker);
        if (w == null || w.title() == null && w.contains() == null) return null;
        Rule rule = new WindowRule(UUID.randomUUID().toString(), snapshot.packageName(), w);
        return matches(ActiveRules.validate(rule), snapshot, -1) ? rule : null;
    }

    record Draft(ElementTargetSelector selector, ReferenceMatcher.Summary summary) {
        int count() { return summary == null ? 0 : summary.evidenceCount(); }
        int ambiguousGroups() { return summary == null ? 0 : summary.ambiguousGroups(); }
        List<Integer> targets() { return selector == null ? List.of() : summary.targets(); }
    }

    record Feed(String availability, ItemScope item) {}
    private record Container(String availability, ElementSelector selector) {}

    static Feed feed(WindowSnapshot snapshot, int selected, int root) {
        if (!snapshot.complete()) return new Feed("INCOMPLETE", null);
        if (root == 0) return new Feed("NOT_IN_LIST", null);
        if (selected == root) return new Feed("ROOT_SELECTED", null);
        var lists = listRoots(snapshot);
        for (int i = selected; i != root; i = snapshot.nodes().get(i).parentIndex()) {
            if (lists[i]) return new Feed("CONTAINER_AMBIGUOUS", null);
        }
        return cardFeed(snapshot, root, null);
    }

    /** Match the boundary in ReferenceMatcher.matchItems, even for a holder with an unknown type. */
    private static boolean[] listRoots(WindowSnapshot snapshot) {
        var nodes = snapshot.nodes();
        boolean[] lists = new boolean[nodes.size()];
        for (int i = 1; i < nodes.size(); i++) {
            var node = nodes.get(i);
            if (node.itemRoot()) lists[node.parentIndex()] = true;
        }
        return lists;
    }

    /** Parents precede children. A nested card starts its own scope even when its binding is unknown. */
    static boolean[] feedHints(WindowSnapshot snapshot) {
        var nodes = snapshot.nodes();
        boolean[] hints = new boolean[nodes.size()];
        if (!snapshot.complete()) return hints;
        boolean[] lists = listRoots(snapshot);
        boolean[] cards = new boolean[nodes.size()];
        var containers = new HashMap<Integer, Container>();
        for (int i = 1; i < nodes.size(); i++) {
            var node = nodes.get(i);
            if (node.itemRoot()) {
                cards[i] = cardFeed(snapshot, i, containers).item() != null;
            } else if (!lists[i]) {
                int parent = node.parentIndex();
                hints[i] = cards[parent] || hints[parent];
            }
        }
        return hints;
    }

    private static Feed cardFeed(WindowSnapshot snapshot, int root, Map<Integer, Container> containers) {
        var card = snapshot.nodes().get(root);
        int listIndex = card.parentIndex();
        if (listIndex < 1 || card.viewType() == null || card.viewClass() == null)
            return new Feed("BINDING_UNKNOWN", null);
        var list = containers == null ? container(snapshot, listIndex)
                : containers.computeIfAbsent(listIndex, index -> container(snapshot, index));
        if (list.selector() == null) return new Feed(list.availability(), null);
        try {
            return new Feed("AVAILABLE", new ItemScope(list.selector(), card.viewClass(), card.viewType()));
        } catch (IllegalArgumentException invalidCard) {
            return new Feed("BINDING_UNKNOWN", null);
        }
    }

    private static Container container(WindowSnapshot snapshot, int listIndex) {
        try {
            return resolveContainer(snapshot, listIndex);
        } catch (IllegalArgumentException invalidSelector) {
            // A path or resource outside the rule format must not prevent browsing other lists.
            return new Container("INCOMPLETE", null);
        }
    }

    private static Container resolveContainer(WindowSnapshot snapshot, int listIndex) {
        var list = snapshot.nodes().get(listIndex);
        if (list.viewClass() == null) return new Container("INCOMPLETE", null);
        String id = available(list.resource());
        var container = new ElementSelector(list.viewClass(), id, null, null,
                id == null ? path(snapshot, listIndex, 0) : null, null);
        var status = ReferenceMatcher.containerStatus(container, snapshot);
        if (status == ReferenceMatcher.Status.AMBIGUOUS) {
            container = new ElementSelector(list.viewClass(), id, null, null, path(snapshot, listIndex, 0), null);
            status = ReferenceMatcher.containerStatus(container, snapshot);
        }
        if (status != MATCHED)
            return new Container(status == ReferenceMatcher.Status.INCOMPLETE ? "INCOMPLETE" : "CONTAINER_AMBIGUOUS", null);
        return new Container("AVAILABLE", container);
    }

    static int itemRoot(WindowSnapshot snapshot, int selected) {
        for (int i = selected; i > 0; i = snapshot.nodes().get(i).parentIndex())
            if (snapshot.nodes().get(i).itemRoot()) return i;
        return 0;
    }

    private static List<Integer> path(WindowSnapshot snapshot, int selected, int root) {
        List<Integer> path = new ArrayList<>();
        for (int i = selected; i != root; i = snapshot.nodes().get(i).parentIndex())
            path.add(snapshot.nodes().get(i).childIndex());
        Collections.reverse(path);
        return path;
    }

    static Draft select(WindowSnapshot snapshot, int selected, ElementConditions evidence,
                        ElementSelectionOptions options, Feed feed, ElementSelector descendant) {
        WindowSelector w = window(snapshot, evidence);
        Draft empty = new Draft(null, null);
        if (w == null || selected < 1 || selected >= snapshot.nodes().size()) return empty;
        var node = snapshot.nodes().get(selected);
        if (options == null) {
            Draft initial = select(snapshot, selected, evidence, ElementSelectionOptions.unique(null), feed, descendant);
            if (initial.selector() != null || available(node.text()) == null) return initial;
            Draft refined = select(snapshot, selected, evidence,
                    ElementSelectionOptions.unique(exact(node.text())), feed, descendant);
            return refined.selector() == null ? initial : refined;
        }
        String resource = available(node.resource());
        if (resource == null && options.text() == null && options.description() == null
                && !options.path() && !options.parent() && descendant == null) return empty;
        int root = options.item() ? itemRoot(snapshot, selected) : 0;
        ItemScope item = options.item() && feed != null ? feed.item() : null;
        if (options.item() && item == null) return empty;
        List<Integer> path = options.path() ? path(snapshot, selected, root) : null;
        String parent = options.parent() ? snapshot.nodes().get(node.parentIndex()).viewClass() : null;
        if (options.parent() && parent == null) return empty;
        ElementSelector element = new ElementSelector(node.viewClass(), resource, options.text(),
                options.description(), path, parent);
        ElementTargetSelector selector = new ElementTargetSelector(w, item, new ElementConditions(element, descendant),
                options.itemRoot() ? Target.ITEM_ROOT : Target.ELEMENT);
        return locate(snapshot, selected, root, selector);
    }

    /** Changing the action target must not recapture a changed window, list or anchor. */
    static Draft retarget(WindowSnapshot snapshot, int selected, ElementTargetSelector previous, Target target) {
        if (previous.item() == null) throw new IllegalArgumentException("Expected a feed selector");
        return locate(snapshot, selected, itemRoot(snapshot, selected), new ElementTargetSelector(
                previous.window(), previous.item(), previous.conditions(), target));
    }

    private static Draft locate(WindowSnapshot snapshot, int selected, int root, ElementTargetSelector selector) {
        var summary = ReferenceMatcher.locate(snapshot.packageName(), selector, snapshot);
        boolean card = selector.target() == Target.ITEM_ROOT;
        boolean selectedMatches = summary.targets().contains(card ? root : selected)
                && (!card || summary.mappedAnchors().contains(selected));
        if (summary.incomplete() || !selectedMatches)
            return new Draft(null, summary);
        return new Draft(selector, summary);
    }

    static List<Integer> targets(ElementTargetSelector selector, WindowSnapshot snapshot) {
        var summary = ReferenceMatcher.locate(snapshot.packageName(), selector, snapshot);
        return summary.incomplete() ? List.of() : summary.targets();
    }

    static List<Integer> targets(ElementRule rule, WindowSnapshot snapshot) {
        var summary = ReferenceMatcher.evaluate(rule, snapshot).summary();
        return summary.incomplete() ? List.of() : summary.targets();
    }

    static boolean matches(Rule rule, WindowSnapshot snapshot, int selected) {
        if (rule instanceof ElementRule element) return targets(element, snapshot).contains(selected);
        return selected == -1 && ReferenceMatcher.evaluate(rule, snapshot).window() == MATCHED;
    }
}
