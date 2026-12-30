package com.firesahc.xposed.godmodepro.runtime.execution;

import com.firesahc.xposed.godmodepro.rule.Rule.*;
import com.firesahc.xposed.godmodepro.runtime.execution.PropertyLedger.Key;
import com.firesahc.xposed.godmodepro.runtime.matching.ObservationRetry;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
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
    private static final Map<Key, Object> HIDE = Map.of(Key.ALPHA, 0f, Key.CLICKABLE, false);
    private static final Map<Key, Object> COLLAPSE = Map.of(
            Key.ALPHA, 0f, Key.CLICKABLE, false, Key.WIDTH, 0, Key.HEIGHT, 0);
    private final Predicate<T> safeSize, hasScrollableAncestor;
    private record Removal(boolean requestedInvisible, boolean invisible, Map<Key, Object> fields) {}
    // Keep the actual requirements of the last pass. A failed read must not weaken preview checks.
    private final Map<T, Removal> removals = new IdentityHashMap<>();
    private long revision;
    private final VisibilityLedger<T> visibility;
    private final PropertyLedger<T> properties;
    private final List<Held<T>> held = new ArrayList<>();

    WindowEffects(VisibilityLedger<T> visibility) { this(visibility, null); }

    public WindowEffects(VisibilityLedger<T> visibility, PropertyLedger<T> properties) {
        this(visibility, properties, view -> true);
    }

    public WindowEffects(VisibilityLedger<T> visibility, PropertyLedger<T> properties, Predicate<T> safeSize) {
        this(visibility, properties, safeSize, view -> false);
    }

    public WindowEffects(VisibilityLedger<T> visibility, PropertyLedger<T> properties,
                         Predicate<T> safeSize, Predicate<T> hasScrollableAncestor) {
        this.hasScrollableAncestor = hasScrollableAncestor;
        this.visibility = visibility;
        this.properties = properties;
        this.safeSize = safeSize;
    }

    public void clear() {
        revision++;
        held.clear();
        removals.clear();
    }

    private void forget(Predicate<T> affected) {
        revision++;
        held.removeIf(effect -> affected.test(effect.view()));
        removals.keySet().removeIf(affected);
    }

    public void invalidate(Predicate<T> affected, boolean restore) {
        forget(affected);
        visibility.invalidate(affected, restore);
        if (properties != null) properties.invalidate(affected);
    }

    /** Called synchronously before the host reuses or detaches this subtree. */
    public void endBinding(Predicate<T> affected) {
        forget(affected);
        visibility.endBinding(affected);
        if (properties != null) properties.endBinding(affected);
    }

    private static Map<Key, Object> fields(Modify m) {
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
        if (operation instanceof Remove remove) {
            if (!visibility.owns(view, remove.invisible())) return false;
            Removal expected = removals.get(view);
            return properties == null || expected != null && expected.requestedInvisible == remove.invisible()
                    && expected.invisible == remove.invisible() && properties.owns(view, expected.fields);
        }
        return properties == null || properties.owns(view, fields((Modify) operation));
    }

    // A temporary collapse may mask a formal size or alpha. During a partial observation
    // keep the contribution only while we still own its effective values.
    private boolean retained(T view, ElementOperation operation) {
        var mask = removals.get(view);
        if (properties == null || mask == null) return applied(view, operation);
        if (!visibility.owns(view, mask.invisible)) return false;
        if (operation instanceof Remove remove)
            return mask.requestedInvisible == remove.invisible() && properties.owns(view, mask.fields);
        var effective = fields((Modify) operation);
        effective.putAll(mask.fields);
        return properties.owns(view, effective);
    }

    /** Only confirmed formal collapses from this observation. Do not reconcile unrelated
     * views or restart existing observation deadlines during a synchronous host callback. */
    public boolean tryCollapse(T view, Collection<String> ids) {
        if (properties == null || ids.isEmpty()) return false;
        long start = revision;
        try {
            if (!safeSize.test(view) || start != revision) return false;
            Object owner = properties.sizeOwner(view);
            if (owner == null || start != revision) return false;
            if (!visibility.collapse(view, () -> start == revision) || start != revision) return false;
            if (!properties.collapse(view, owner, COLLAPSE, () -> start == revision)
                    || start != revision || !visibility.owns(view, false) || start != revision) return false;
        } catch (RuntimeException unavailable) {
            // The ledgers retain any writes still owed a restore. A failed attempt
            // cannot authorize a synchronous retry or create a formal contribution.
            return false;
        }
        removals.put(view, new Removal(false, false, COLLAPSE));
        var missing = new HashSet<>(ids);
        for (Held<T> h : held) if (h.view() == view) missing.remove(h.ruleId());
        for (String id : missing) held.add(new Held<>(id, view, DEFAULT, new ObservationRetry()));
        return true;
    }

    // Resolve automatic risk once before preview writes. A failed preview batch cannot
    // authorize its own partial collapses when we restore the formal plan.
    private Set<T> lateCollapses(List<Held<T>> formal) {
        Set<T> late = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Held<T> h : formal) {
            if (!(h.operation instanceof Remove remove) || remove.invisible()) continue;
            T view = h.view;
            // A rule refresh clears contributions but leaves both physical ledgers intact.
            if (properties != null && visibility.owns(view, false) && properties.owns(view, COLLAPSE)) continue;
            if (hasScrollableAncestor.test(view)) late.add(view);
        }
        return late;
    }

    private void apply(List<Held<T>> formal, Set<T> late, Set<T> previewCollapses) {
        Map<T, Boolean> modes = new IdentityHashMap<>();
        Map<T, Map<Key, Object>> desired = new IdentityHashMap<>();
        for (var h : formal) {
            if (h.operation instanceof Remove remove)
                modes.merge(h.view, remove.invisible(), (a, b) -> a && b);
            else desired.computeIfAbsent(h.view, v -> new EnumMap<>(Key.class)).putAll(fields((Modify) h.operation));
        }
        Set<T> invisible = Collections.newSetFromMap(new IdentityHashMap<>());
        modes.forEach((view, mode) -> {
            if (mode || (late.contains(view) && !previewCollapses.contains(view))) invisible.add(view);
        });
        long start = revision;
        visibility.reconcile(modes.keySet(), invisible);
        if (properties == null || start != revision) return;
        removals.clear();
        for (var entry : modes.entrySet()) {
            T view = entry.getKey();
            boolean keep = invisible.contains(view);
            if (!visibility.owns(view, keep)) continue;
            Map<Key, Object> required = HIDE;
            try {
                if (!keep && safeSize.test(view) && properties.supportsSize(view)) required = COLLAPSE;
                if (start == revision) removals.put(view, new Removal(entry.getValue(), keep, required));
            } catch (RuntimeException unavailable) {
                // Formal effects retain visibility and interaction protection. Preview must fail.
            }
            if (start != revision) return;
            desired.computeIfAbsent(view, v -> new EnumMap<>(Key.class)).putAll(required);
        }
        properties.reconcile(desired);
    }

    Outcome reconcile(RuleIndex.Plan plan, IntFunction<T> viewAt, Set<T> expected,
                      Predicate<T> attached, long now) {
        return reconcile(plan, viewAt, expected, attached, now, DEFAULT, "");
    }

    public Outcome reconcile(RuleIndex.Plan plan, IntFunction<T> viewAt, Set<T> expected,
                             Predicate<T> attached, long now, ElementOperation temporary, String previewId) {
        long start = revision;
        long deadline = Long.MAX_VALUE;
        List<Held<T>> next = new ArrayList<>();
        for (Held<T> previous : held) {
            if (plan != null && !plan.incomplete().contains(previous.ruleId)) continue;
            T view = previous.view;
            if (!attached.test(view) || previous.retry.incomplete(now, true, retained(view, previous.operation))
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
        Set<T> late = lateCollapses(next);
        if (start != revision) return new Outcome(false, Long.MAX_VALUE);
        if (preview) {
            // Evaluate the candidate with its persisted priority. A losing field cannot
            // be previewed as a success and then silently disappear after publication.
            var combined = new ArrayList<>(next);
            for (T view : expected) combined.add(new Held<>(previewId, view, temporary, new ObservationRetry()));
            combined.sort(Comparator.comparing(Held::ruleId));
            apply(combined, late, DEFAULT.equals(temporary) ? expected : Set.of());
        } else apply(next, late, Set.of());
        if (start != revision) return new Outcome(false, Long.MAX_VALUE);
        if (preview && expected.stream().anyMatch(view -> !applied(view, temporary))) {
            apply(next, late, Set.of());
            preview = false;
        }
        if (start != revision) return new Outcome(false, Long.MAX_VALUE);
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
