package com.firesahc.xposed.godmodepro.runtime.execution;

import org.junit.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.*;

public class WindowEffectsTest {
    private static final class Item {
        boolean hidden, refuse, detached, refuseRestore;
        int writes;
    }

    private final Item a = new Item(), b = new Item(), c = new Item();
    private final List<Item> items = List.of(a, b, c);
    private final VisibilityLedger<Item> ledger = new VisibilityLedger<>(new VisibilityLedger.Access<Item>() {
                @Override public boolean visible(Item item) { return !item.hidden; }
                @Override public boolean hidden(Item item) { return item.hidden; }
                @Override public void setHidden(Item item, boolean hidden) {
                    if (item.refuse || !hidden && item.refuseRestore) return;
                    item.hidden = hidden;
                    item.writes++;
                }
            });
    private final WindowEffects<Item> effects = new WindowEffects<>(ledger);

    @Test public void keepSpaceRestoresOnlyTheVisibilityModeWeWrote() {
        int[] mode = {0};
        var visibility = new VisibilityLedger<Item>(new VisibilityLedger.Access<>() {
            public boolean visible(Item item) { return mode[0] == 0; }
            public boolean hidden(Item item) { return mode[0] == 8; }
            public boolean hidden(Item item, boolean invisible) { return mode[0] == (invisible ? 4 : 8); }
            public void setHidden(Item item, boolean value) { mode[0] = value ? 8 : 0; }
            public void hide(Item item, boolean keepSpace) { mode[0] = keepSpace ? 4 : 8; }
        });
        visibility.reconcile(Set.of(a), Set.of(a));
        assertEquals(4, mode[0]);
        visibility.invalidate(v -> true, true);
        assertEquals(0, mode[0]);
        visibility.reconcile(Set.of(a), Set.of(a));
        mode[0] = 8;
        visibility.dispose();
        assertEquals(8, mode[0]);
    }

    @Test public void countOnlyObservedTransitionsAndSeparateHostTakeover() {
        c.refuse = true;
        ledger.reconcile(Set.of(a, b, c));
        ledger.reconcile(Set.of(a, b));
        assertEquals(2, ledger.drain(VisibilityLedger.Change.HIDDEN));
        assertEquals(0, ledger.drain(VisibilityLedger.Change.HIDDEN));
        assertEquals(1, ledger.drain(VisibilityLedger.Change.APPLY_FAILED));
        ledger.invalidate(item -> item == a, false);
        ledger.dispose();
        assertEquals(1, ledger.drain(VisibilityLedger.Change.HOST_WRITE));
        assertEquals(1, ledger.drain(VisibilityLedger.Change.RESTORED));
        assertEquals(1, a.writes);
        assertEquals(2, b.writes);
    }

    private WindowEffects.Outcome apply(RuleIndex.Plan plan, Set<Item> preview, long now) {
        return effects.reconcile(plan, i -> items.get(i - 1), preview, item -> !item.detached, now);
    }

    @Test public void overlappingEffectsStayHiddenUntilLastContributionIsRemoved() {
        RuleIndex.Plan both = new RuleIndex.Plan(Set.of(), Map.of("a", List.of(1, 2), "b", List.of(2)),
                Set.of(), List.of(3, 2));
        assertTrue(apply(both, Set.of(b, c), 0).previewApplied());
        assertTrue(apply(both, Set.of(b, c), 1).previewApplied());
        assertTrue(a.hidden && b.hidden && c.hidden);
        apply(new RuleIndex.Plan(Set.of(), Map.of("b", List.of(2)), Set.of(), List.of()), null, 2);
        assertFalse(a.hidden || c.hidden);
        assertTrue(b.hidden);
        assertEquals(1, b.writes);
        apply(new RuleIndex.Plan(Set.of(), Map.of(), Set.of(), List.of()), null, 3);
        assertFalse(b.hidden);
        assertEquals(2, b.writes);
    }

    @Test public void previewRejectsEqualCountReplacementAndRollsBackPartialWrites() {
        RuleIndex.Plan plan = new RuleIndex.Plan(Set.of(), Map.of("a", List.of(1)), Set.of(), List.of(1, 2, 3));
        c.refuse = true;
        assertFalse(apply(plan, Set.of(a, b, c), 0).previewApplied());
        assertTrue(a.hidden);
        assertFalse(b.hidden || c.hidden);
        c.refuse = false;
        RuleIndex.Plan changed = new RuleIndex.Plan(Set.of(), Map.of("a", List.of(1)), Set.of(), List.of(1, 3));
        assertFalse(apply(changed, Set.of(a, b), 1).previewApplied());
        assertTrue(a.hidden);
        assertEquals(0, c.writes);
    }

    @Test public void incompleteObservationRetainsOnlyAttachedFormalTargetsUntilFirstDeadline() {
        apply(new RuleIndex.Plan(Set.of(), Map.of("all", List.of(1, 2)), Set.of(), List.of(3)), Set.of(c), 0);
        RuleIndex.Plan partial = new RuleIndex.Plan(Set.of(), Map.of(), Set.of("all"), List.of());
        assertEquals(210, apply(partial, Set.of(c), 10).deadline());
        assertTrue(a.hidden && b.hidden);
        assertFalse(c.hidden);
        b.detached = true;
        assertEquals(210, apply(null, null, 205).deadline());
        assertTrue(a.hidden);
        assertFalse(b.hidden);
        assertEquals(Long.MAX_VALUE, apply(partial, null, 210).deadline());
        assertFalse(a.hidden || b.hidden || c.hidden);
    }

    @Test public void unbindReleasesDescendantsAndPreviewBeforeReuseEvenDuringRetry() {
        RuleIndex.Plan plan = new RuleIndex.Plan(Set.of(), Map.of("ad", List.of(1, 2)), Set.of(), List.of(3));
        assertTrue(apply(plan, Set.of(c), 0).previewApplied());
        effects.invalidate(item -> item == c, true);
        assertFalse(c.hidden);
        assertEquals(210, apply(null, null, 10).deadline());
        effects.invalidate(item -> item == a, true);
        assertFalse(a.hidden);
        assertTrue(b.hidden);
        assertEquals(210, apply(null, null, 20).deadline());
        assertFalse(a.hidden);
        assertTrue(b.hidden);
        apply(plan, Set.of(c), 30);
        assertTrue(a.hidden);
        assertEquals(3, a.writes);
    }

    @Test public void sameValueHostWriteDropsOwnershipWithoutRestoringOnUnbind() {
        apply(new RuleIndex.Plan(Set.of(), Map.of("ad", List.of(1, 2)), Set.of(), List.of()), null, 0);
        effects.invalidate(item -> item == a, false);
        effects.invalidate(item -> true, true);
        assertTrue(a.hidden);
        assertEquals(1, a.writes);
        assertFalse(b.hidden);
        assertEquals(Long.MAX_VALUE, apply(null, null, 10).deadline());
    }

    @Test public void failedRestoreReleasesOnlyRecycledRowsAndCannotRetryAgainstNewBinding() {
        var plan = new RuleIndex.Plan(Set.of(), Map.of("ad", List.of(1, 2)), Set.of(), List.of());
        apply(plan, null, 0);
        a.refuseRestore = true;
        effects.endBinding(item -> item == a);
        assertEquals(1, ledger.drain(VisibilityLedger.Change.RESTORE_FAILED));
        assertFalse(ledger.owns(a));
        assertTrue(ledger.owns(b));
        a.refuseRestore = false;
        a.hidden = true; // The next row happens to be hidden by its host.
        assertEquals(210, apply(null, null, 10).deadline());
        apply(null, null, 210);
        assertTrue(a.hidden);
        assertEquals(1, a.writes);
        assertFalse(b.hidden);
    }

    @Test public void failedInvalidationRestoreRemainsOwnedUntilNextPass() {
        ledger.reconcile(Set.of(a));
        a.refuseRestore = true;
        ledger.invalidate(item -> item == a, true);
        assertTrue(a.hidden);
        assertTrue(ledger.owns(a));
        assertEquals(1, ledger.drain(VisibilityLedger.Change.RESTORE_FAILED));

        a.refuseRestore = false;
        ledger.reconcile(Set.of());
        assertFalse(a.hidden);
        assertFalse(ledger.owns(a));
    }
}
