package com.firesahc.xposed.godmodepro.runtime.execution;

import com.firesahc.xposed.godmodepro.rule.Rule.*;
import com.firesahc.xposed.godmodepro.runtime.execution.PropertyLedger.Key;
import com.firesahc.xposed.godmodepro.runtime.matching.ObservationRetry;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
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

    private boolean forget(Predicate<T> affected, boolean checkCollapse) {
        revision++;
        held.removeIf(effect -> affected.test(effect.view()));
        boolean owned = false;
        var entries = removals.entrySet().iterator();
        while (entries.hasNext()) {
            var entry = entries.next();
            T view = entry.getKey();
            if (!affected.test(view)) continue;
            Removal removal = entry.getValue();
            if (checkCollapse && !owned && properties != null && !removal.requestedInvisible
                    && !removal.invisible && COLLAPSE.equals(removal.fields)) {
                owned = visibility.owns(view, false) && properties.owns(view, COLLAPSE);
            }
            entries.remove();
        }
        return owned;
    }

    public void invalidate(Predicate<T> affected, boolean restore) {
        forget(affected, false);
        visibility.invalidate(affected, restore);
        if (properties != null) properties.invalidate(affected);
    }

    /** Called synchronously before the host reuses or detaches this subtree. */
    public void endBinding(Predicate<T> affected) {
        endBinding(affected, false);
    }

    /** Signals whether a fresh check is useful. Never transfers ownership to the next binding. */
    public boolean endBinding(Predicate<T> affected, boolean checkCollapse) {
        boolean owned = forget(affected, checkCollapse);
        visibility.endBinding(affected);
        if (properties != null) properties.endBinding(affected);
        return owned;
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

    /** Both passes merge contributions in UUID order before imposing any visibility mask. */
    private static final class Effect {
        Remove removal;
        final Map<Key, Object> values = new EnumMap<>(Key.class);

        void merge(ElementOperation op) {
            if (op instanceof Remove remove) {
                if (removal == null || !remove.invisible()) removal = remove;
            } else values.putAll(fields((Modify) op));
        }
    }

    /** A true result authorizes a single visibility recheck for a fully owned collapse only.
     * The caller passes every matching ID for this view, including non-triggering rules. */
    public boolean applyEarly(T view, Collection<String> ids, RuleIndex.Plan plan,
                              boolean allowText, BooleanSupplier current) {
        if (properties == null || ids.isEmpty() || plan.closeMatched()) return false;
        long start = revision;
        BooleanSupplier valid = () -> start == revision && current.getAsBoolean();
        var ordered = new ArrayList<>(ids);
        ordered.sort(String::compareTo);
        var effect = new Effect();
        for (String id : ordered) {
            ElementOperation op = plan.operations().get(id);
            if (op == null) return false;
            effect.merge(op);
        }
        // A pending owner may still win the next full pass. Never displace it or renew its timer.
        for (var old : held) {
            if (old.view != view || !plan.incomplete().contains(old.ruleId)) continue;
            if (old.operation instanceof Remove) return false;
            var reserved = fields((Modify) old.operation).keySet();
            if (effect.removal != null && !Collections.disjoint(reserved,
                    effect.removal.invisible() ? HIDE.keySet() : COLLAPSE.keySet())) return false;
            effect.values.keySet().removeAll(reserved);
        }
        boolean collapse = DEFAULT.equals(effect.removal);
        var patch = new LinkedHashMap<>(effect.values);
        patch.remove(Key.IMAGE);
        Object text = patch.remove(Key.TEXT);
        boolean writeText = allowText && text != null;
        if (!collapse && !writeText && !patch.containsKey(Key.WIDTH) && !patch.containsKey(Key.HEIGHT)
                && !patch.containsKey(Key.SIZE)) return false;
        Map<Key, Object> mask = collapse ? COLLAPSE : effect.removal != null ? HIDE : Map.of();
        patch.putAll(mask);
        if (writeText) patch.put(Key.TEXT, text); // setText can re-enter host logic, so write last.
        try {
            if (!valid.getAsBoolean() || !safeSize.test(view) || !valid.getAsBoolean()) return false;
            Object owner = null;
            if (patch.containsKey(Key.WIDTH) || patch.containsKey(Key.HEIGHT)) {
                owner = properties.sizeOwner(view);
                if (owner == null || !valid.getAsBoolean()) return false;
            }
            if (effect.removal != null) {
                // Keep the recovery record if only the caller's batch was invalidated by the setter.
                if (!visibility.patch(view, !collapse, valid, () -> start == revision) || !valid.getAsBoolean())
                    return false;
            } else if (visibility.tracks(view)) return false;
            properties.patch(view, owner, patch, valid);
            if (!valid.getAsBoolean()) return false;
            if (effect.removal != null && (!visibility.owns(view, !collapse)
                    || !properties.owns(view, mask) || !valid.getAsBoolean())) return false;
            var updates = confirmed(view, ordered, plan, patch, mask, effect.removal);
            if (!valid.getAsBoolean()) return false;
            if (effect.removal != null) removals.put(view, new Removal(!collapse, !collapse, mask));
            held.removeIf(h -> h.view == view && updates.containsKey(h.ruleId));
            held.addAll(updates.values());
            return collapse;
        } catch (RuntimeException unavailable) {
            // The ledgers retain any writes still owed a restore.
            return false;
        }
    }

    /** A sparse patch cannot claim a deferred image, a losing field or a refused setter. */
    private Map<String, Held<T>> confirmed(T view, List<String> ordered, RuleIndex.Plan plan,
                                           Map<Key, Object> patch, Map<Key, Object> mask, Remove removal) {
        var previous = new HashMap<String, Held<T>>();
        for (var h : held) if (h.view == view) previous.put(h.ruleId, h);
        var updates = new HashMap<String, Held<T>>();
        var remaining = EnumSet.copyOf(patch.keySet());
        remaining.removeAll(mask.keySet());
        // Attribute each winning field to its last contributor, even for equal requests.
        for (int i = ordered.size() - 1; i >= 0; i--) {
            String id = ordered.get(i);
            var old = previous.get(id);
            ElementOperation op = plan.operations().get(id);
            if (op instanceof Modify modify) {
                var done = fields(modify);
                int count = done.size();
                done.entrySet().removeIf(e -> !remaining.remove(e.getKey())
                        || !properties.owns(view, Map.of(e.getKey(), e.getValue())));
                if (done.isEmpty()) continue;
                if (old != null && old.operation instanceof Modify saved) {
                    var prior = fields(saved);
                    prior.forEach((key, value) -> {
                        if (!patch.containsKey(key) && properties.owns(view, Map.of(key, value)))
                            done.put(key, value);
                    });
                }
                if (done.size() != count) {
                    op = new Modify((Integer) done.get(Key.WIDTH), (Integer) done.get(Key.HEIGHT),
                            (Float) done.get(Key.ALPHA), (Float) done.get(Key.SIZE),
                            (String) done.get(Key.TEXT), (String) done.get(Key.IMAGE));
                }
            } else if (!op.equals(removal)) continue;
            updates.put(id, new Held<>(id, view, op, old == null ? new ObservationRetry() : old.retry));
        }
        return updates;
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
        Map<T, Effect> effects = new IdentityHashMap<>();
        for (var h : formal) effects.computeIfAbsent(h.view, v -> new Effect()).merge(h.operation);
        Map<T, Boolean> modes = new IdentityHashMap<>();
        Map<T, Map<Key, Object>> desired = new IdentityHashMap<>();
        effects.forEach((view, effect) -> {
            if (effect.removal != null) modes.put(view, effect.removal.invisible());
            if (!effect.values.isEmpty()) desired.put(view, effect.values);
        });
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
