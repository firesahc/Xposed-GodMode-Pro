package com.firesahc.xposed.godmodepro.runtime.execution;

import com.firesahc.xposed.godmodepro.rule.Rule.*;
import com.firesahc.xposed.godmodepro.runtime.execution.PropertyLedger.Key;
import com.firesahc.xposed.godmodepro.runtime.matching.ObservationRetry;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntFunction;
import java.util.function.Predicate;

/** One session. Match indices are resolved only against the observation which produced them. */
public final class WindowEffects<T> {
    private record Held<T>(String ruleId, T view, ElementOperation operation, ObservationRetry retry) {}
    public record Outcome(boolean previewApplied, long deadline) {}
    private static final Remove DEFAULT = new Remove(false);
    private final VisibilityLedger<T> visibility;
    private final PropertyLedger<T> properties;
    private final List<Held<T>> held = new ArrayList<>();

    WindowEffects(VisibilityLedger<T> visibility) { this(visibility, null); }

    public WindowEffects(VisibilityLedger<T> visibility, PropertyLedger<T> properties) {
        this.visibility = visibility;
        this.properties = properties;
    }

    public void clear() { held.clear(); }

    public void invalidate(Predicate<T> affected, boolean restore) {
        held.removeIf(effect -> affected.test(effect.view()));
        visibility.invalidate(affected, restore);
        if (properties != null) properties.invalidate(affected);
    }

    /** Called synchronously before the host reuses or detaches this subtree. */
    public void endBinding(Predicate<T> affected) {
        held.removeIf(effect -> affected.test(effect.view()));
        visibility.endBinding(affected);
        if (properties != null) properties.endBinding(affected);
    }

    private static Map<Key, Object> fields(ElementOperation operation) {
        if (operation instanceof Remove) return Map.of(Key.ALPHA, 0f, Key.CLICKABLE, false);
        Modify m = (Modify) operation;
        var result = new EnumMap<Key, Object>(Key.class);
        if (m.width() != null) result.put(Key.WIDTH, m.width());
        if (m.height() != null) result.put(Key.HEIGHT, m.height());
        if (m.alpha() != null) result.put(Key.ALPHA, m.alpha());
        if (m.text() != null) result.put(Key.TEXT, m.text());
        if (m.textSize() != null) result.put(Key.SIZE, m.textSize());
        if (m.image() != null) result.put(Key.IMAGE, m.image());
        return result;
    }

    public boolean applied(T view, ElementOperation operation) {
        if (operation instanceof Remove remove && !visibility.owns(view, remove.invisible())) return false;
        return properties == null || properties.owns(view, fields(operation));
    }

    private void apply(List<Held<T>> formal) {
        Map<T, Boolean> modes = new IdentityHashMap<>();
        Map<T, Map<Key, Object>> desired = new IdentityHashMap<>();
        for (var h : formal) {
            if (h.operation instanceof Remove remove)
                modes.merge(h.view, remove.invisible(), (a, b) -> a && b);
            else desired.computeIfAbsent(h.view, v -> new EnumMap<>(Key.class)).putAll(fields(h.operation));
        }
        Set<T> invisible = Collections.newSetFromMap(new IdentityHashMap<>());
        modes.forEach((view, mode) -> { if (mode) invisible.add(view); });
        visibility.reconcile(modes.keySet(), invisible);
        if (properties == null) return;
        // Never disable clicks or zero alpha when the host refused the visibility write.
        for (T view : modes.keySet()) {
            if (visibility.owns(view))
                desired.computeIfAbsent(view, v -> new EnumMap<>(Key.class)).putAll(fields(DEFAULT));
        }
        properties.reconcile(desired);
    }

    Outcome reconcile(RuleIndex.Plan plan, IntFunction<T> viewAt, Set<T> expected,
                      Predicate<T> attached, long now) {
        return reconcile(plan, viewAt, expected, attached, now, DEFAULT, "");
    }

    public Outcome reconcile(RuleIndex.Plan plan, IntFunction<T> viewAt, Set<T> expected,
                             Predicate<T> attached, long now, ElementOperation temporary, String previewId) {
        long deadline = Long.MAX_VALUE;
        List<Held<T>> next = new ArrayList<>();
        for (Held<T> previous : held) {
            if (plan != null && !plan.incomplete().contains(previous.ruleId)) continue;
            T view = previous.view;
            if (!attached.test(view) || previous.retry.incomplete(now, true, applied(view, previous.operation))
                    != ObservationRetry.Decision.HOLD_UNTIL_DEADLINE) continue;
            deadline = Math.min(deadline, previous.retry.deadline());
            next.add(previous);
        }
        if (plan != null) {
            plan.targets().forEach((id, indices) -> {
                ElementOperation operation = plan.operations().getOrDefault(id, DEFAULT);
                for (int index : indices)
                    next.add(new Held<>(id, viewAt.apply(index), operation, new ObservationRetry()));
            });
        }
        // Stable per-property tie break even when rules arrive in a different order.
        next.sort(Comparator.comparing(Held::ruleId));
        boolean preview = plan != null && temporary != null && expected != null && !expected.isEmpty()
                && plan.previewTargets().size() == expected.size();
        if (preview) {
            Set<T> actual = Collections.newSetFromMap(new IdentityHashMap<>());
            for (int index : plan.previewTargets()) actual.add(viewAt.apply(index));
            preview = actual.size() == expected.size() && actual.containsAll(expected);
        }
        if (preview) {
            // Evaluate the candidate with its persisted priority. A losing field cannot
            // be previewed as a success and then silently disappear after publication.
            var combined = new ArrayList<>(next);
            for (T view : expected) combined.add(new Held<>(previewId, view, temporary, new ObservationRetry()));
            combined.sort(Comparator.comparing(Held::ruleId));
            apply(combined);
        } else apply(next);
        if (preview && expected.stream().anyMatch(view -> !applied(view, temporary))) {
            apply(next);
            preview = false;
        }
        held.clear();
        held.addAll(next);
        return new Outcome(preview, deadline);
    }

    /** Compatibility entry point retained for existing instrumentation and callers. */
    @Deprecated
    public Outcome reconcile(RuleIndex.Plan plan, IntFunction<T> viewAt, Set<T> expected,
                             Predicate<T> attached, long now, RuleIndex ignored,
                             ElementOperation temporary, String previewId) {
        return reconcile(plan, viewAt, expected, attached, now, temporary, previewId);
    }
}
