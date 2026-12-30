package com.firesahc.xposed.godmodepro.runtime.window;

import android.view.View;
import android.view.ViewGroup;

import com.firesahc.xposed.godmodepro.rule.Rule;
import com.firesahc.xposed.godmodepro.runtime.execution.RuleIndex;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;

/** Cheap filters only. Authorization always comes from this observation's complete plan. */
final class EarlyElements {
    enum Candidate { NONE, LAYOUT, COLLAPSE }
    private static final int MAX_NODES = 256;

    private EarlyElements() {}

    static Candidate candidate(View child, List<Rule.ElementSelector> collapse,
                               List<Rule.ElementSelector> layout) {
        if (collapse.isEmpty() && layout.isEmpty()) return Candidate.NONE;
        var pending = new ArrayDeque<View>();
        pending.push(child);
        int remaining = MAX_NODES;
        boolean foundLayout = false;
        while (!pending.isEmpty() && remaining-- > 0) {
            View view = pending.pop();
            if (view.getVisibility() != View.VISIBLE) continue;
            if (matches(view, collapse)) return Candidate.COLLAPSE;
            if (!foundLayout && matches(view, layout)) {
                if (collapse.isEmpty()) return Candidate.LAYOUT;
                foundLayout = true;
            }
            if (view instanceof ViewGroup group) {
                int count = group.getChildCount();
                if (count > remaining - pending.size()) return Candidate.NONE;
                for (int i = count - 1; i >= 0; i--) pending.push(group.getChildAt(i));
            }
        }
        return foundLayout ? Candidate.LAYOUT : Candidate.NONE;
    }

    private static boolean matches(View view, List<Rule.ElementSelector> anchors) {
        String resource = null;
        for (var anchor : anchors) {
            if (anchor.viewClass() == null && anchor.resource() == null && anchor.parentClass() == null)
                continue;
            if (anchor.viewClass() != null && !anchor.viewClass().equals(view.getClass().getName()))
                continue;
            if (anchor.parentClass() != null && (view.getParent() == null
                    || !anchor.parentClass().equals(view.getParent().getClass().getName()))) continue;
            if (anchor.resource() == null) return true;
            if (resource == null) resource = WindowTree.resourceName(view);
            if (anchor.resource().equals(resource)) return true;
        }
        return false;
    }

    record Target(View view, List<String> ids, List<String> collapses) {
        Target(View view) { this(view, new ArrayList<>(), new ArrayList<>()); }

        void add(String id, Rule.ElementOperation op) {
            ids.add(id);
            if (op instanceof Rule.Remove remove && !remove.invisible()) collapses.add(id);
        }
    }

    static Collection<Target> targets(View child, WindowTree tree, RuleIndex.Plan plan) {
        // Indices are unique within this snapshot and preserve parent-before-child order.
        var targets = new TreeMap<Integer, Target>();
        plan.targets().forEach((id, indices) -> {
            for (int i : indices) {
                View view = tree.view(i);
                if (within(view, child, Set.of()))
                    targets.computeIfAbsent(i, ignored -> new Target(view)).add(id, plan.operations().get(id));
            }
        });
        targets.values().removeIf(t -> t.collapses.isEmpty()
                && t.ids.stream().noneMatch(id -> RuleIndex.layoutChange(plan.operations().get(id))));
        return targets.values();
    }

    static boolean within(View target, View child, Set<View> collapsed) {
        for (View v = target; v != null; v = v.getParent() instanceof View parent ? parent : null) {
            if (v != target && collapsed.contains(v)) return false;
            if (v == child) return true;
        }
        return false;
    }
}
