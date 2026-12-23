package com.firesahc.xposed.godmodepro.runtime.window;

import com.firesahc.xposed.godmodepro.rule.ActiveRules;
import com.firesahc.xposed.godmodepro.rule.Rule;
import com.firesahc.xposed.godmodepro.rule.Rule.*;
import com.firesahc.xposed.godmodepro.runtime.matching.ReferenceMatcher;
import com.firesahc.xposed.godmodepro.runtime.observation.WindowSnapshot;

import java.util.UUID;

import static com.firesahc.xposed.godmodepro.runtime.matching.ReferenceMatcher.Status.MATCHED;

/** Drafts must select the same node when evaluated as a saved rule. */
final class RuleCapture {
    private RuleCapture() {}

    static boolean heading(String resource) {
        String name = resource.substring(resource.lastIndexOf('/') + 1);
        return name.equals("alertTitle") || name.equals("title") || name.endsWith("_title");
    }

    static Rule create(WindowSnapshot snapshot, int selected, boolean whole, boolean matchText) {
        if (!snapshot.complete() || snapshot.kind() == null || snapshot.host().isEmpty()) return null;
        boolean activity = snapshot.kind() == Kind.ACTIVITY;
        String heading = snapshot.title();
        if (!activity && (heading == null || !heading.isEmpty() && Rule.placeholder(heading))) return null;
        TextCondition title = activity || heading.isEmpty() ? null : new TextCondition(Mode.EXACT, heading);
        ElementSelector element = null;
        if (!whole || title == null || selected > 0) {
            if (selected <= 0 || selected >= snapshot.nodes().size()) return null;
            WindowSnapshot.Node node = snapshot.nodes().get(selected);
            String resource = node.resource();
            if (resource != null && resource.isEmpty()) resource = null;
            boolean hasText = node.text() != null && !node.text().isEmpty();
            if (!whole && matchText && !hasText) return null;
            TextCondition text = (whole || matchText) && hasText ? new TextCondition(Mode.EXACT, node.text()) : null;
            if (resource == null && text == null) return null;
            element = new ElementSelector(node.viewClass(), resource, text, null, null, null);
        }
        WindowSelector window = new WindowSelector(snapshot.kind(), snapshot.host(),
                activity ? null : snapshot.owner(), title, null, whole ? element : null);
        String id = UUID.randomUUID().toString();
        Rule draft = whole ? new WindowRule(id, snapshot.packageName(), window)
                : new ElementRule(id, snapshot.packageName(), window, null, element, Cardinality.UNIQUE, Target.ELEMENT);
        return matches(ActiveRules.validate(draft), snapshot, whole ? -1 : selected) ? draft : null;
    }

    static boolean matches(Rule rule, WindowSnapshot snapshot, int selected) {
        var result = ReferenceMatcher.evaluate(rule, snapshot);
        if (result.window() != MATCHED) return false;
        if (rule instanceof WindowRule) return selected == -1;
        if (selected < 1 || result.groups().size() != 1) return false;
        var group = result.groups().get(0);
        return group.status() == MATCHED && group.targets().size() == 1 && group.targets().get(0) == selected;
    }
}
