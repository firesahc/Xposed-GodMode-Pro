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

    record Draft(ElementRule rule, int count, List<Integer> targets) {}

    static Draft select(WindowSnapshot snapshot, int selected, int evidence, WindowRuntime.Options options) {
        WindowSelector w = window(snapshot, evidence);
        Draft empty = new Draft(null, 0, List.of());
        if (w == null || selected < 1 || selected >= snapshot.nodes().size()) return empty;
        var node = snapshot.nodes().get(selected);
        if (options == null) {
            Draft initial = select(snapshot, selected, evidence, new WindowRuntime.Options(null, null, false, false, false));
            if (initial.rule() != null || available(node.text()) == null) return initial;
            Draft refined = select(snapshot, selected, evidence,
                    new WindowRuntime.Options(exact(node.text()), null, false, false, false));
            return refined.rule() == null ? initial : refined;
        }
        String resource = available(node.resource());
        if (resource == null && options.text() == null && options.description() == null
                && !options.path() && !options.parent()) return empty;
        List<Integer> path = null;
        if (options.path()) {
            path = new ArrayList<>();
            for (int i = selected; i > 0; i = snapshot.nodes().get(i).parentIndex())
                path.add(snapshot.nodes().get(i).childIndex());
            Collections.reverse(path);
        }
        String parent = options.parent() ? snapshot.nodes().get(node.parentIndex()).viewClass() : null;
        if (options.parent() && parent == null) return empty;
        ElementSelector element = new ElementSelector(node.viewClass(), resource, options.text(),
                options.description(), path, parent);
        ElementRule rule = new ElementRule(UUID.randomUUID().toString(), snapshot.packageName(), w, null,
                element, options.all() ? Cardinality.ALL : Cardinality.UNIQUE, Target.ELEMENT);
        var result = ReferenceMatcher.evaluate(ActiveRules.validate(rule), snapshot);
        if (result.window() != MATCHED) return empty;
        var group = result.groups().get(0);
        if (group.status() != MATCHED || !group.targets().contains(selected))
            return new Draft(null, group.candidateCount(), List.of());
        return new Draft(rule, group.candidateCount(), group.targets());
    }

    static List<Integer> targets(ElementRule rule, WindowSnapshot snapshot) {
        var result = ReferenceMatcher.evaluate(rule, snapshot);
        if (result.window() != MATCHED || result.groups().size() != 1) return List.of();
        var group = result.groups().get(0);
        return group.status() == MATCHED ? group.targets() : List.of();
    }

    static boolean matches(Rule rule, WindowSnapshot snapshot, int selected) {
        if (rule instanceof ElementRule element) return targets(element, snapshot).contains(selected);
        return selected == -1 && ReferenceMatcher.evaluate(rule, snapshot).window() == MATCHED;
    }
}
