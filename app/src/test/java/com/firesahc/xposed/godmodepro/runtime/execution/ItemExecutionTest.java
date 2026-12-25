package com.firesahc.xposed.godmodepro.runtime.execution;

import com.firesahc.xposed.godmodepro.BuildConfig;
import com.firesahc.xposed.godmodepro.rule.Rule.*;
import com.firesahc.xposed.godmodepro.rule.RuleCodec;
import com.firesahc.xposed.godmodepro.runtime.matching.IndexedMatcher;
import com.firesahc.xposed.godmodepro.runtime.matching.ReferenceMatcher;
import com.firesahc.xposed.godmodepro.runtime.observation.WindowSnapshot;
import com.firesahc.xposed.godmodepro.runtime.observation.WindowSnapshot.Node;

import org.junit.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

public class ItemExecutionTest {
    private static final String PKG = "com.firesahc.xposed.godmodepro.testtarget";
    private static final String HOST = PKG + "/.ListLabActivity";
    private static final String RESOURCE = PKG + ":id/feed";
    private static final Node ROOT = new Node(-1, -1, "Root", "", "", "", null, false);
    private static final Node LIST = new Node(0, 0, "List", RESOURCE, "", "", null, false);

    private static Node card(int parent, int index, Integer type) {
        return new Node(parent, index, "Card", "", "", "", type, true);
    }

    private static Node badge(int parent, int index) {
        return new Node(parent, index, "Label", "", "Ad", "", null, false);
    }

    private static WindowSnapshot page(Node... nodes) {
        return new WindowSnapshot(PKG, Kind.ACTIVITY, HOST, "", "", "", List.of(nodes), true);
    }

    private static ElementRule rule(Cardinality count, Target target) {
        WindowSelector window = new WindowSelector(Kind.ACTIVITY, HOST, null, null, null, null);
        ElementSelector list = new ElementSelector("List", RESOURCE, null, null, null, null);
        ElementSelector marker = new ElementSelector(null, null, new TextCondition(Mode.EXACT, "Ad"),
                null, null, null);
        return new ElementRule(UUID.randomUUID().toString(), PKG, window, new ItemScope(list, "Card", 0),
                marker, count, target);
    }

    private static RuleIndex.Plan plan(WindowSnapshot snapshot, ElementRule rule) {
        assumeTrue(BuildConfig.DEBUG);
        assertEquals(ReferenceMatcher.evaluate(rule, snapshot), new IndexedMatcher(snapshot).evaluate(rule));
        RuleIndex.Plan plan = new RuleIndex(PKG, List.of(RuleCodec.encode(rule))).evaluate(snapshot, rule);
        assertEquals(plan.targets().getOrDefault(rule.id(), List.of()), plan.previewTargets());
        return plan;
    }

    @Test public void releaseRejectsItemRulesEvenInLabPackage() {
        assumeTrue(!BuildConfig.DEBUG);
        ElementRule rule = rule(Cardinality.ALL, Target.ITEM_ROOT);
        assertThrows(IllegalArgumentException.class, () -> ReferenceMatcher.locate(PKG, rule.selector(), page(ROOT)));
        assertThrows(IllegalArgumentException.class, () -> new RuleIndex(PKG, List.of(RuleCodec.encode(rule))));
        assertThrows(IllegalArgumentException.class, () -> new RuleIndex(PKG, List.of()).evaluate(page(ROOT), rule));
    }

    @Test public void countFourMarkersBeforeMappingToThreeCardsOrExcludingAnAmbiguousCard() {
        WindowSnapshot snapshot = page(ROOT, LIST, card(1, 0, 0), badge(2, 0), card(1, 1, 0), badge(4, 0),
                card(1, 2, 0), badge(6, 0), badge(6, 1));
        RuleIndex.Plan unique = plan(snapshot, rule(Cardinality.UNIQUE, Target.ITEM_ROOT));
        assertEquals(4, unique.previewEvidenceCount());
        assertEquals(1, unique.previewAmbiguousGroups());
        assertEquals(List.of(2, 4), unique.previewTargets());
        RuleIndex.Plan all = plan(snapshot, rule(Cardinality.ALL, Target.ITEM_ROOT));
        assertEquals(4, all.previewEvidenceCount());
        assertEquals(0, all.previewAmbiguousGroups());
        assertEquals(List.of(2, 4, 6), all.previewTargets());
        assertEquals(List.of(3, 5, 7, 8), plan(snapshot, rule(Cardinality.ALL, Target.ELEMENT)).previewTargets());
    }

    @Test public void unknownTypeDoesNotExtendOtherGroupsAndNestedContainerCannotSupplyEvidence() {
        ElementRule rule = rule(Cardinality.ALL, Target.ITEM_ROOT);
        WindowSnapshot snapshot = page(ROOT, LIST, card(1, 0, null), badge(2, 0), card(1, 1, 0), badge(4, 0),
                card(1, 2, 0), new Node(6, 0, "List", "", "Ad", "", null, false), card(7, 0, 0), badge(8, 0));
        RuleIndex.Plan plan = plan(snapshot, rule);
        assertEquals(Map.of(rule.id(), List.of(4)), plan.targets());
        assertEquals(1, plan.previewEvidenceCount());
        assertTrue(plan.incomplete().isEmpty());
        assertTrue(plan(page(ROOT, LIST), rule).targets().isEmpty());
        assertTrue(plan(page(ROOT, LIST, card(1, 0, 0), badge(2, 0),
                new Node(0, 1, "List", RESOURCE, "", "", null, false)), rule).targets().isEmpty());
    }
}
