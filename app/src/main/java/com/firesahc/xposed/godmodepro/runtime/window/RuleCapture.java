package com.firesahc.xposed.godmodepro.runtime.window;

import com.firesahc.xposed.godmodepro.rule.ActiveRules;
import com.firesahc.xposed.godmodepro.rule.Rule;
import com.firesahc.xposed.godmodepro.rule.Rule.*;
import com.firesahc.xposed.godmodepro.runtime.matching.ReferenceMatcher;
import com.firesahc.xposed.godmodepro.runtime.observation.WindowSnapshot;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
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

    static ElementSelector marker(WindowSnapshot.Node node) {
        if (node.text() == null || node.description() == null)
            throw new IllegalArgumentException("Unreadable window evidence");
        String resource = available(node.resource());
        if (resource == null && available(node.text()) == null && available(node.description()) == null)
            throw new IllegalArgumentException("Missing window evidence");
        return new ElementSelector(node.viewClass(), resource, exact(node.text()), exact(node.description()), null, null);
    }

    static boolean sameMarker(WindowSnapshot snapshot, int index, ElementSelector expected) {
        if (index < 1 || !snapshot.complete()) return false;
        try {
            return marker(snapshot.nodes().get(index)).equals(expected);
        } catch (IllegalArgumentException unavailable) {
            return false;
        }
    }

    private static WindowSelector window(WindowSnapshot snapshot, int evidence) {
        if (!snapshot.complete() || snapshot.kind() == null || snapshot.host().isEmpty()) return null;
        boolean activity = snapshot.kind() == Kind.ACTIVITY;
        String heading = snapshot.title();
        if (!activity && (heading == null || !heading.isEmpty() && Rule.placeholder(heading))) return null;
        return new WindowSelector(snapshot.kind(), snapshot.host(), activity ? null : snapshot.owner(),
                activity ? null : exact(heading), null, evidence > 0 ? marker(snapshot.nodes().get(evidence)) : null);
    }

    static Rule close(WindowSnapshot snapshot, int evidence) {
        if (evidence >= snapshot.nodes().size()) return null;
        WindowSelector w = window(snapshot, evidence);
        if (w == null || w.title() == null && w.contains() == null) return null;
        Rule rule = new WindowRule(UUID.randomUUID().toString(), snapshot.packageName(), w);
        return matches(ActiveRules.validate(rule), snapshot, -1) ? rule : null;
    }

    record Draft(ElementRule rule, int count, List<Integer> targets, int ambiguousGroups) {}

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

    static Draft select(WindowSnapshot snapshot, int selected, int evidence, ElementSelectionOptions options) {
        return select(snapshot, selected, evidence, options, new Remove(false));
    }

    static Draft select(WindowSnapshot snapshot, int selected, int evidence, ElementSelectionOptions options,
                        ElementOperation operation) {
        WindowSelector w = window(snapshot, evidence);
        Draft empty = new Draft(null, 0, List.of(), 0);
        if (w == null || selected < 1 || selected >= snapshot.nodes().size()) return empty;
        var node = snapshot.nodes().get(selected);
        if (options == null) {
            Draft initial = select(snapshot, selected, evidence, new ElementSelectionOptions(null, null, false, false, false), operation);
            if (initial.rule() != null || available(node.text()) == null) return initial;
            Draft refined = select(snapshot, selected, evidence,
                    new ElementSelectionOptions(exact(node.text()), null, false, false, false), operation);
            return refined.rule() == null ? initial : refined;
        }
        String resource = available(node.resource());
        if (resource == null && options.text() == null && options.description() == null
                && !options.path() && !options.parent()) return empty;
        int root = options.item() ? itemRoot(snapshot, selected) : 0;
        ItemScope item = null;
        if (options.item()) {
            if (root == 0 || options.path() && selected == root) return empty;
            var card = snapshot.nodes().get(root);
            if (card.parentIndex() < 1 || options.matchType() && card.viewType() == null) return empty;
            var list = snapshot.nodes().get(card.parentIndex());
            String id = available(list.resource());
            var container = new ElementSelector(list.viewClass(), id, null, null,
                    id == null ? path(snapshot, card.parentIndex(), 0) : null, null);
            item = new ItemScope(container, card.viewClass(), options.matchType() ? card.viewType() : null);
        }
        List<Integer> path = options.path() ? path(snapshot, selected, root) : null;
        String parent = options.parent() ? snapshot.nodes().get(node.parentIndex()).viewClass() : null;
        if (options.parent() && parent == null) return empty;
        ElementSelector element = new ElementSelector(node.viewClass(), resource, options.text(),
                options.description(), path, parent);
        ElementTargetSelector selector = new ElementTargetSelector(w, item, element,
                options.all() ? Cardinality.ALL : Cardinality.UNIQUE, options.itemRoot() ? Target.ITEM_ROOT : Target.ELEMENT);
        ElementRule rule = new ElementRule(UUID.randomUUID().toString(), snapshot.packageName(), selector, operation);
        var summary = ReferenceMatcher.evaluate(ActiveRules.validate(rule), snapshot).summary();
        boolean selectedMatches = summary.targets().contains(options.itemRoot() ? root : selected)
                && (!options.itemRoot() || targets(evidenceRule(rule), snapshot).contains(selected));
        if (summary.incomplete() || !selectedMatches)
            return new Draft(null, summary.evidenceCount(), List.of(), summary.ambiguousGroups());
        return new Draft(rule, summary.evidenceCount(), summary.targets(), summary.ambiguousGroups());
    }

    static ElementRule evidenceRule(ElementRule rule) {
        if (rule.target() == Target.ELEMENT) return rule;
        return new ElementRule(rule.id(), rule.packageName(), new ElementTargetSelector(rule.window(),
                rule.item(), rule.element(), rule.cardinality(), Target.ELEMENT), rule.operation());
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
