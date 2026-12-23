package com.firesahc.xposed.godmodepro.runtime.execution;

import com.firesahc.xposed.godmodepro.runtime.matching.ObservationRetry;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.IntFunction;
import java.util.function.Predicate;

/** One session. Each formal contribution has its own deadline, even for overlapping rules. */
public final class WindowEffects<T> {
    private record Held<T>(String ruleId, T view, ObservationRetry retry) {}
    public record Outcome(boolean previewApplied, long deadline) {}

    private final VisibilityLedger<T> visibility;
    private final List<Held<T>> held = new ArrayList<>();

    public WindowEffects(VisibilityLedger<T> visibility) { this.visibility = visibility; }

    public void clear() { held.clear(); }

    /** Release the outgoing binding before reuse. A host write instead supersedes our ownership. */
    public void invalidate(Predicate<T> affected, boolean restore) {
        held.removeIf(effect -> affected.test(effect.view()));
        visibility.invalidate(affected, restore);
    }

    public Outcome reconcile(RuleIndex.Plan plan, IntFunction<T> viewAt, Set<T> expected,
                             Predicate<T> attached, long now) {
        long deadline = Long.MAX_VALUE;
        Set<T> wanted = Collections.newSetFromMap(new IdentityHashMap<>());
        List<Held<T>> next = new ArrayList<>();
        for (Held<T> previous : held) {
            if (plan != null && !plan.incomplete().contains(previous.ruleId())) continue;
            T view = previous.view();
            if (!attached.test(view) || previous.retry().incomplete(now, true, visibility.owns(view))
                    != ObservationRetry.Decision.HOLD_UNTIL_DEADLINE) continue;
            deadline = Math.min(deadline, previous.retry().deadline());
            next.add(previous);
            wanted.add(view);
        }
        if (plan != null) {
            plan.targets().forEach((id, indices) -> {
                for (int index : indices) {
                    T view = viewAt.apply(index);
                    wanted.add(view);
                    next.add(new Held<>(id, view, new ObservationRetry()));
                }
            });
        }
        boolean preview = plan != null && expected != null && !expected.isEmpty()
                && plan.previewTargets().size() == expected.size();
        if (preview) {
            Set<T> actual = Collections.newSetFromMap(new IdentityHashMap<>());
            for (int index : plan.previewTargets()) actual.add(viewAt.apply(index));
            preview = actual.size() == expected.size() && actual.containsAll(expected);
            if (preview) wanted.addAll(actual);
        }
        visibility.reconcile(wanted);
        held.clear();
        for (Held<T> effect : next) {
            if (visibility.owns(effect.view())) held.add(effect);
        }
        if (preview) {
            for (T view : expected) {
                if (visibility.owns(view)) continue;
                // A refused preview write rolls back temporary effects only.
                wanted.clear();
                for (Held<T> effect : held) wanted.add(effect.view());
                visibility.reconcile(wanted);
                preview = false;
                break;
            }
        }
        return new Outcome(preview, deadline);
    }
}
