package com.firesahc.xposed.godmodepro.runtime.execution;

import com.firesahc.xposed.godmodepro.runtime.execution.PropertyLedger.Key;
import com.firesahc.xposed.godmodepro.rule.Rule.*;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import com.firesahc.xposed.godmodepro.rule.RuleCodec;
import com.firesahc.xposed.godmodepro.runtime.observation.WindowSnapshot;
import java.util.Set;
import org.junit.Test;
import static org.junit.Assert.*;

public class PropertyLedgerTest {
    private final Object view = new Object();
    private final Map<Key, Object> host = new EnumMap<>(Key.class);
    private Key refused;
    private Key throwAfterWrite;
    private Key failReads;
    private int failedReads;
    private boolean failAfterWrite;
    private Object params = new Object();
    private int layouts, sizeReads;
    private Runnable onLayout;
    private final PropertyLedger<Object> ledger = new PropertyLedger<>(new PropertyLedger.Access<>() {
        public Object sizeOwner(Object v) { sizeReads++; return params; }
        public void writeSize(Object v, Object owner, Integer width, Integer height) {
            assertSame(params, owner);
            layouts++;
            if (width != null) write(v, Key.WIDTH, width);
            if (height != null) write(v, Key.HEIGHT, height);
            if (onLayout != null) onLayout.run();
        }
        public Object read(Object v, Key key) {
            if (key == failReads && failedReads > 0) { failedReads--; throw new IllegalStateException("read failed"); }
            return host.get(key);
        }
        public Object resolve(Object v, Key key, Object request) {
            return request;
        }
        public void write(Object v, Key key, Object value) {
            if (key == refused) throw new IllegalArgumentException();
            host.put(key, value);
            if (failAfterWrite && key == failReads) { failedReads = 2; failAfterWrite = false; }
            if (key == throwAfterWrite) throw new IllegalStateException("write failed after mutation");
        }
    });

    @Test public void patchesLeaveOmittedAxesAndUnrelatedFieldsAlone() {
        host.put(Key.WIDTH, -1);
        host.put(Key.HEIGHT, -2);
        host.put(Key.ALPHA, 1f);
        ledger.reconcile(Map.of(view, Map.of(Key.WIDTH, 80)));
        ledger.patch(view, params, Map.of(Key.HEIGHT, 100), () -> true);
        assertEquals(80, host.get(Key.WIDTH));
        assertEquals(100, host.get(Key.HEIGHT));
        int reads = sizeReads;
        ledger.patch(view, null, Map.of(Key.ALPHA, 0.5f), () -> true);
        assertEquals(reads, sizeReads);
        assertEquals(2, layouts);
        assertTrue(ledger.owns(view, Map.of(Key.WIDTH, 80, Key.HEIGHT, 100, Key.ALPHA, 0.5f)));
        ledger.reconcile(Map.of(view, Map.of(Key.HEIGHT, 100)));
        assertEquals(-1, host.get(Key.WIDTH));
        assertEquals(100, host.get(Key.HEIGHT));
        assertEquals(1f, host.get(Key.ALPHA));
    }

    @Test public void dimensionsCommitTogetherAndRestorePerAxis() {
        host.put(Key.WIDTH, -1);
        host.put(Key.HEIGHT, -2);
        for (int i = 0; i < 100; i++)
            ledger.reconcile(Map.of(view, Map.of(Key.WIDTH, 0, Key.HEIGHT, 0)));
        assertEquals(1, layouts);
        assertEquals(-1, ledger.original(view, Key.WIDTH, 0));
        assertEquals(-2, ledger.original(view, Key.HEIGHT, 0));
        host.put(Key.HEIGHT, 350);
        ledger.reconcile(Map.of());
        assertEquals(2, layouts);
        assertEquals(-1, host.get(Key.WIDTH));
        assertEquals(350, host.get(Key.HEIGHT));
    }

    @Test public void transientSizeReadFailureKeepsTheOriginalBaseline() {
        host.put(Key.HEIGHT, -2);
        failReads = Key.HEIGHT;
        failAfterWrite = true;
        ledger.reconcile(Map.of(view, Map.of(Key.HEIGHT, 0)));
        assertEquals(0, host.get(Key.HEIGHT));
        ledger.reconcile(Map.of());
        assertEquals(-2, host.get(Key.HEIGHT));
    }

    @Test public void replacementParametersCannotInheritEqualSizeBaselines() {
        assertTrue(ledger.supportsSize(view));
        host.put(Key.WIDTH, 100);
        host.put(Key.HEIGHT, 200);
        ledger.reconcile(Map.of(view, Map.of(Key.WIDTH, 0, Key.HEIGHT, 0)));
        params = new Object();
        assertFalse(ledger.owns(view, Map.of(Key.HEIGHT, 0)));
        assertEquals(0, ledger.original(view, Key.WIDTH, 0));
        host.put(Key.HEIGHT, 300);
        ledger.reconcile(Map.of(view, Map.of(Key.WIDTH, 0, Key.HEIGHT, 0)));
        ledger.invalidate(v -> true);
        assertEquals(0, host.get(Key.WIDTH));
        assertEquals(300, host.get(Key.HEIGHT));
        params = null;
        assertFalse(ledger.supportsSize(view));
    }

    @Test public void sizeSetterReplacingParametersCannotRestoreIntoNewOwner() {
        host.put(Key.WIDTH, 100);
        host.put(Key.HEIGHT, 200);
        onLayout = () -> params = new Object();
        ledger.reconcile(Map.of(view, Map.of(Key.WIDTH, 0, Key.HEIGHT, 0)));
        ledger.endBinding(v -> true);
        assertEquals(1, layouts);
        assertEquals(0, host.get(Key.WIDTH));
        assertEquals(0, host.get(Key.HEIGHT));
    }

    @Test public void reentrantRecycleStopsRemainingFieldsAndRestoresBothDimensions() {
        host.put(Key.WIDTH, 100);
        host.put(Key.HEIGHT, 200);
        host.put(Key.ALPHA, 1f);
        onLayout = () -> {
            onLayout = null;
            ledger.endBinding(v -> true);
        };
        ledger.reconcile(Map.of(view, Map.of(Key.WIDTH, 0, Key.HEIGHT, 0, Key.ALPHA, 0f)));
        assertEquals(100, host.get(Key.WIDTH));
        assertEquals(200, host.get(Key.HEIGHT));
        assertEquals(1f, host.get(Key.ALPHA));
        assertFalse(ledger.owns(view, Map.of(Key.WIDTH, 0)));
    }

    @Test public void throwingSizeSetterRestoresAndFailedReleaseRetriesOnlyWithinBinding() {
        host.put(Key.WIDTH, 100);
        host.put(Key.HEIGHT, 200);
        throwAfterWrite = Key.HEIGHT;
        ledger.reconcile(Map.of(view, Map.of(Key.WIDTH, 0, Key.HEIGHT, 0)));
        assertEquals(100, host.get(Key.WIDTH));
        assertEquals(200, host.get(Key.HEIGHT));
        throwAfterWrite = null;
        ledger.reconcile(Map.of(view, Map.of(Key.HEIGHT, 0)));
        refused = Key.HEIGHT;
        ledger.invalidate(v -> true);
        refused = null;
        ledger.reconcile(Map.of());
        assertEquals(200, host.get(Key.HEIGHT));
        ledger.reconcile(Map.of(view, Map.of(Key.HEIGHT, 0)));
        refused = Key.HEIGHT;
        ledger.endBinding(v -> true);
        refused = null;
        ledger.reconcile(Map.of());
        assertEquals(0, host.get(Key.HEIGHT));
    }

    @Test public void textMatchesAgainstHostAndRepeatedWritesPreserveOriginalWidth() {
        host.put(Key.WIDTH, 5);
        host.put(Key.TEXT, "before");
        for (int i = 0; i < 5; i++)
            ledger.reconcile(Map.of(view, Map.of(Key.TEXT, "after", Key.WIDTH, 7)));
        assertEquals(7, host.get(Key.WIDTH));
        assertEquals("before", ledger.original(view, Key.TEXT, "after"));
        host.put(Key.TEXT, "host");
        assertEquals("host", ledger.original(view, Key.TEXT, "host"));
        ledger.reconcile(Map.of());
        assertEquals("host", host.get(Key.TEXT));
        assertEquals(5, host.get(Key.WIDTH));
    }

    @Test public void partialFailureAndRebindingRestoreOnlyOwnedFields() {
        host.put(Key.ALPHA, 1f);
        host.put(Key.WIDTH, 45);
        refused = Key.WIDTH;
        ledger.reconcile(Map.of(view, Map.of(Key.ALPHA, 0.5f, Key.WIDTH, 30)));
        assertFalse(ledger.owns(view, Map.of(Key.WIDTH, 30)));
        assertEquals(0.5f, host.get(Key.ALPHA));
        refused = null;
        ledger.invalidate(v -> true);
        assertEquals(1f, host.get(Key.ALPHA));
        host.put(Key.ALPHA, 0.2f);
        ledger.reconcile(Map.of());
        assertEquals(0.2f, host.get(Key.ALPHA));
    }

    @Test public void setterThatMutatesThenThrowsIsStillRolledBack() {
        host.put(Key.ALPHA, 1f);
        throwAfterWrite = Key.ALPHA;
        ledger.reconcile(Map.of(view, Map.of(Key.ALPHA, 0.5f)));
        assertEquals(1f, host.get(Key.ALPHA));
        assertFalse(ledger.owns(view, Map.of(Key.ALPHA, 0.5f)));
    }

    @Test public void unreadablePostWriteRetainsRecoveryUntilValueCanBeChecked() {
        host.put(Key.ALPHA, 1f);
        failReads = Key.ALPHA;
        failAfterWrite = true; // post-write observation and immediate rollback check
        ledger.reconcile(Map.of(view, Map.of(Key.ALPHA, 0.5f)));
        assertEquals(0.5f, host.get(Key.ALPHA));
        ledger.reconcile(Map.of());
        assertEquals(1f, host.get(Key.ALPHA));
    }

    @Test public void invalidateKeepsFailedRestoreForRetryWithoutOverwritingHostChange() {
        host.put(Key.ALPHA, 1f);
        ledger.reconcile(Map.of(view, Map.of(Key.ALPHA, 0.5f)));
        refused = Key.ALPHA;
        ledger.invalidate(v -> true);
        assertEquals(0.5f, host.get(Key.ALPHA));
        refused = null;
        ledger.reconcile(Map.of());
        assertEquals(1f, host.get(Key.ALPHA));

        ledger.reconcile(Map.of(view, Map.of(Key.ALPHA, 0.5f)));
        host.put(Key.ALPHA, 0.2f);
        ledger.invalidate(v -> true);
        assertEquals(0.2f, host.get(Key.ALPHA));
    }

    @Test public void failedRestoreNeverLeaksOldTextIntoAnotherBindingWithTheSameValue() {
        var effects = new WindowEffects<Object>(new VisibilityLedger<>(null), ledger);
        host.put(Key.TEXT, "old row");
        host.put(Key.ALPHA, 1f);
        ledger.reconcile(Map.of(view, Map.of(Key.TEXT, "common", Key.ALPHA, 0.4f)));
        refused = Key.TEXT;
        effects.endBinding(v -> v == view);
        assertEquals(1f, host.get(Key.ALPHA));
        assertFalse(ledger.owns(view, Map.of(Key.TEXT, "common")));
        refused = null;
        host.put(Key.TEXT, "common");
        assertEquals("common", ledger.original(view, Key.TEXT, host.get(Key.TEXT)));
        ledger.reconcile(Map.of(view, Map.of(Key.TEXT, "new edit")));
        ledger.reconcile(Map.of());
        assertEquals("common", host.get(Key.TEXT));
    }

    @Test public void ruleOrderDoesNotAffectConflictsOrRestoration() {
        String pkg = "example.app";
        var window = new WindowSelector(Kind.ACTIVITY, pkg + "/Main", null, null, null, null);
        var selector = new ElementSelector("Label", null, null, null, null, null);
        var target = new ElementTargetSelector(window, null, new ElementConditions(selector, null), Target.ELEMENT);
        String first = RuleCodec.encode(new ElementRule("00000000-0000-0000-0000-000000000001", pkg, target,
                new Modify(null, null, 0.3f, null, "new", null)));
        String second = RuleCodec.encode(new ElementRule("00000000-0000-0000-0000-000000000002", pkg, target,
                new Modify(null, null, 0.8f, null, null, null)));
        var snapshot = new WindowSnapshot(pkg, Kind.ACTIVITY, window.host(), "Panel", "", "", List.of(
                new WindowSnapshot.Node(-1, -1, "Root", "", "", "", null, false),
                new WindowSnapshot.Node(0, 0, "Label", "", "host", "", null, false)), true);
        host.put(Key.ALPHA, 1f);
        host.put(Key.TEXT, "host");
        var effects = new WindowEffects<Object>(new VisibilityLedger<>(null), ledger);
        var current = new RuleIndex(pkg, List.of(second));
        var candidate = (ElementRule) RuleCodec.decode(first);
        var outcome = effects.reconcile(current.evaluate(snapshot, candidate), i -> view, Set.of(view),
                v -> true, 0, candidate.operation(), candidate.id());
        assertFalse(outcome.previewApplied());
        assertEquals(0.8f, host.get(Key.ALPHA));
        assertEquals("host", host.get(Key.TEXT));
        for (var rules : List.of(List.of(first, second), List.of(second, first), List.of(first), List.<String>of())) {
            var index = new RuleIndex(pkg, rules);
            var plan = index.evaluate(snapshot, null);
            assertEquals(rules.size(), plan.targets().size());
            effects.reconcile(plan, i -> view, null, v -> true, 0, null, "");
            assertEquals(rules.size() == 2 ? 0.8f : rules.isEmpty() ? 1f : 0.3f, host.get(Key.ALPHA));
            assertEquals(rules.isEmpty() ? "host" : "new", host.get(Key.TEXT));
        }
    }

    @Test public void failedPreviewReleasesAllTemporaryFields() {
        host.put(Key.ALPHA, 1f);
        host.put(Key.WIDTH, 45);
        refused = Key.WIDTH;
        var effects = new WindowEffects<Object>(new VisibilityLedger<>(null), ledger);
        var plan = new RuleIndex.Plan(Set.of(), Map.of(), Set.of(), List.of(1));
        var modify = new Modify(20, null, 0.5f, null, null, null);
        var result = effects.reconcile(plan, i -> view, Set.of(view), v -> true, 0, modify, "preview");
        assertFalse(result.previewApplied());
        assertEquals(1f, host.get(Key.ALPHA));
        assertEquals(45, host.get(Key.WIDTH));
    }
}
