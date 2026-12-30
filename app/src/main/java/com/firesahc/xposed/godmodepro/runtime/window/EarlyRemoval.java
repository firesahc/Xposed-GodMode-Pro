package com.firesahc.xposed.godmodepro.runtime.window;

import android.view.View;
import android.view.ViewGroup;
import com.firesahc.xposed.godmodepro.rule.Rule;
import com.firesahc.xposed.godmodepro.runtime.execution.RuleIndex;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** Filters cannot authorize writes. Only the complete, current window plan can do that. */
final class EarlyRemoval {
    private static final int MAX_NODES = 256;

    private EarlyRemoval() {}

    static boolean candidate(View child, List<Rule.ElementSelector> anchors) {
        var pending = new ArrayDeque<View>();
        pending.push(child);
        int remaining = MAX_NODES;
        while (!pending.isEmpty() && remaining-- > 0) {
            View view = pending.pop();
            if (view.getVisibility() != View.VISIBLE) continue;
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
            if (view instanceof ViewGroup group) {
                int count = group.getChildCount();
                if (count > remaining - pending.size()) return false;
                for (int i = count - 1; i >= 0; i--) pending.push(group.getChildAt(i));
            }
        }
        return false;
    }

    static Map<View, List<String>> targets(View child, WindowTree tree, RuleIndex.Plan plan) {
        var result = new IdentityHashMap<View, List<String>>();
        plan.targets().forEach((id, indices) -> {
            if (!(plan.operations().get(id) instanceof Rule.Remove remove) || remove.invisible()) return;
            for (int i : indices) {
                View target = tree.view(i);
                if (outermost(target, child, Map.of()))
                    result.computeIfAbsent(target, ignored -> new ArrayList<>()).add(id);
            }
        });
        return result;
    }

    static boolean outermost(View target, View child, Map<View, ?> targets) {
        for (View v = target; v != null; v = v.getParent() instanceof View parent ? parent : null) {
            if (v != target && targets.containsKey(v)) return false;
            if (v == child) return true;
        }
        return false;
    }
}
