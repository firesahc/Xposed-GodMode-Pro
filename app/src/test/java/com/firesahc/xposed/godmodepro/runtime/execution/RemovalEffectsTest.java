package com.firesahc.xposed.godmodepro.runtime.execution;

import com.firesahc.xposed.godmodepro.rule.Rule.ElementOperation;
import com.firesahc.xposed.godmodepro.rule.Rule.Modify;
import com.firesahc.xposed.godmodepro.rule.Rule.Remove;
import com.firesahc.xposed.godmodepro.runtime.execution.PropertyLedger.Key;
import org.junit.Test;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.Assert.*;

public class RemovalEffectsTest {
    private static final Remove GONE = new Remove(false), KEEP = new Remove(true);
    private static final Modify RESIZE = new Modify(300, 120, 0.4f, null, null, null);
    private static final class Row {
        int mode;
        boolean safe = true, refuse, broken;
        final Map<Key, Object> values = new EnumMap<>(Map.of(
                Key.WIDTH, -1, Key.HEIGHT, -2, Key.ALPHA, 1f, Key.CLICKABLE, true));

        void check(int visibility, int width, int height, float alpha) {
            assertEquals(visibility, mode);
            assertEquals(width, values.get(Key.WIDTH));
            assertEquals(height, values.get(Key.HEIGHT));
            assertEquals(alpha, values.get(Key.ALPHA));
            assertEquals(mode == 0, values.get(Key.CLICKABLE));
        }
    }

    private final Row row = new Row(), other = new Row();
    private final VisibilityLedger<Row> visibility = new VisibilityLedger<>(new VisibilityLedger.Access<>() {
        public boolean visible(Row v) { return v.mode == 0; }
        public boolean hidden(Row v) { return v.mode == 8; }
        public boolean hidden(Row v, boolean keep) { return v.mode == (keep ? 4 : 8); }
        public void setHidden(Row v, boolean hide) { v.mode = hide ? 8 : 0; }
        public void hide(Row v, boolean keep) { if (!v.refuse) v.mode = keep ? 4 : 8; }
    });
    private final PropertyLedger<Row> properties = new PropertyLedger<>(new PropertyLedger.Access<>() {
        public Object sizeOwner(Row v) {
            if (v.broken) throw new IllegalStateException();
            return v;
        }
        public Object read(Row v, Key key) { return v.values.get(key); }
        public Object resolve(Row v, Key key, Object request) { return request; }
        public void write(Row v, Key key, Object value) { v.values.put(key, value); }
    });
    private final WindowEffects<Row> effects = new WindowEffects<>(visibility, properties, v -> v.safe);

    private boolean apply(Map<String, ElementOperation> rules, ElementOperation preview) {
        var targets = rules.keySet().stream().collect(Collectors.toMap(id -> id, id -> List.of(1)));
        var plan = new RuleIndex.Plan(false, targets, Set.of(), List.of(1), 1, 0, rules);
        return effects.reconcile(plan, i -> row, Set.of(row), v -> true, 0, preview, "preview").previewApplied();
    }

    @Test public void winningModeMasksOnlyItsOwnFields() {
        apply(Map.of("a", GONE, "b", KEEP, "z", RESIZE), null);
        row.check(8, 0, 0, 0f);
        apply(Map.of("a", RESIZE, "z", KEEP), null);
        row.check(4, 300, 120, 0f);
        apply(Map.of("a", RESIZE), null);
        row.check(0, 300, 120, 0.4f);
        apply(Map.of(), null);
        row.check(0, -1, -2, 1f);
    }

    @Test public void previewTransfersToFormalWithoutCapturingZero() {
        assertTrue(apply(Map.of(), GONE));
        apply(Map.of("saved", GONE), null);
        assertFalse(apply(Map.of("saved", GONE), RESIZE));
        row.check(8, 0, 0, 0f);
        effects.endBinding(v -> v == row);
        row.check(0, -1, -2, 1f);
    }

    @Test public void incompleteFrameAfterTemporaryCollapseRestoresFormalResizeUntilDeadline() {
        assertTrue(apply(Map.of("formal", RESIZE), GONE));
        row.check(8, 0, 0, 0f);
        var partial = new RuleIndex.Plan(false, Map.of(), Set.of("formal"), List.of());
        var outcome = effects.reconcile(partial, i -> row, null, v -> true, 10);
        row.check(0, 300, 120, 0.4f);
        assertTrue(outcome.deadline() < Long.MAX_VALUE);
        effects.reconcile(partial, i -> row, null, v -> true, outcome.deadline());
        row.check(0, -1, -2, 1f);
    }

    @Test public void unsafeBindingAndRefusedVisibilityDoNotChangeSize() {
        row.safe = false;
        apply(Map.of("x", GONE), null);
        row.check(8, -1, -2, 0f);
        apply(Map.of(), null);
        row.safe = true;
        row.refuse = true;
        assertFalse(apply(Map.of(), GONE));
        row.check(0, -1, -2, 1f);
    }

    @Test public void inaccessibleDimensionsRejectWholeBatchAndReleaseTemporaryEffects() {
        other.broken = true;
        var plan = new RuleIndex.Plan(false, Map.of(), Set.of(), List.of(1, 2));
        assertFalse(effects.reconcile(plan, i -> i == 1 ? row : other, Set.of(row, other),
                v -> true, 0, GONE, "p").previewApplied());
        row.check(0, -1, -2, 1f);
        other.check(0, -1, -2, 1f);
    }
}
