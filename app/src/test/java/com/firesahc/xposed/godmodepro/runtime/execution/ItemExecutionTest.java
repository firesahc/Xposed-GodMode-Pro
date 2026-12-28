package com.firesahc.xposed.godmodepro.runtime.execution;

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

public class ItemExecutionTest {
    private static final String PKG = "example.feed";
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

    private static ElementRule rule(Target target) {
        WindowSelector window = new WindowSelector(Kind.ACTIVITY, HOST, null, null, null, null);
        ElementSelector list = new ElementSelector("List", RESOURCE, null, null, null, null);
        ElementSelector marker = new ElementSelector("Label", null, new TextCondition(Mode.EXACT, "Ad"),
                null, null, null);
        return new ElementRule(UUID.randomUUID().toString(), PKG, window, new ItemScope(list, "Card", 0),
                marker, target);
    }

    private static RuleIndex.Plan plan(WindowSnapshot snapshot, ElementRule rule) {
        assertEquals(ReferenceMatcher.evaluate(rule, snapshot), new IndexedMatcher(snapshot).evaluate(rule));
        RuleIndex.Plan plan = new RuleIndex(PKG, List.of(RuleCodec.encode(rule))).evaluate(snapshot, rule);
        assertEquals(plan.targets().getOrDefault(rule.id(), List.of()), plan.previewTargets());
        return plan;
    }

    @Test public void ordinaryPackageAcceptsVerifiedScopeButNeedsObservedCards() {
        ElementRule rule = rule(Target.ITEM_ROOT);
        assertFalse(new RuleIndex(PKG, List.of()).hasItems());
        assertTrue(new RuleIndex(PKG, List.of(RuleCodec.encode(rule))).hasItems());
        assertEquals(List.of(), ReferenceMatcher.locate(PKG, rule.selector(), page(ROOT, LIST)).targets());
        assertTrue(plan(page(ROOT, LIST, new Node(1, 0, "Card", "", "", "", null, false),
                badge(2, 0)), rule).targets().isEmpty());
    }

    @Test public void structuralRuleIsBoundToOneListAndNeverFallsBackToSimilarLabels() {
        ElementRule sample = rule(Target.ELEMENT);
        ElementSelector position = new ElementSelector("Label", null, null, null, List.of(1), null);
        ElementRule structural = new ElementRule(sample.id(), PKG, sample.window(), sample.item(), position, Target.ELEMENT);
        WindowSnapshot snapshot = page(ROOT, LIST,
                card(1, 0, 0), badge(2, 1),
                card(1, 1, 0), new Node(4, 1, "Label", "", "Dynamic", "", null, false),
                card(1, 2, 0), badge(6, 2),
                card(1, 3, 1), badge(8, 1),
                new Node(0, 1, "List", PKG + ":id/other", "", "", null, false),
                card(10, 0, 0), badge(11, 1), badge(0, 2));
        assertEquals(List.of(3, 5), plan(snapshot, structural).previewTargets());
        assertEquals(List.of(3, 7), plan(snapshot, sample).previewTargets());
    }

    @Test public void countFourMarkersAndExcludeTheAmbiguousCardForEitherTarget() {
        WindowSnapshot snapshot = page(ROOT, LIST, card(1, 0, 0), badge(2, 0), card(1, 1, 0), badge(4, 0),
                card(1, 2, 0), badge(6, 0), badge(6, 1));
        RuleIndex.Plan unique = plan(snapshot, rule(Target.ITEM_ROOT));
        assertEquals(4, unique.previewEvidenceCount());
        assertEquals(1, unique.previewAmbiguousGroups());
        assertEquals(List.of(2, 4), unique.previewTargets());
        assertEquals(List.of(3, 5), plan(snapshot, rule(Target.ELEMENT)).previewTargets());
    }

    @Test public void unknownTypeDoesNotExtendOtherGroupsAndNestedContainerCannotSupplyEvidence() {
        ElementRule rule = rule(Target.ITEM_ROOT);
        WindowSnapshot snapshot = page(ROOT, LIST, card(1, 0, null), badge(2, 0), card(1, 1, 0), badge(4, 0),
                card(1, 2, 0), new Node(6, 0, "List", "", "Ad", "", null, false), card(7, 0, 0), badge(8, 0));
        assertEquals(ReferenceMatcher.evaluate(rule, snapshot), new IndexedMatcher(snapshot).evaluate(rule));
        RuleIndex.Plan plan = new RuleIndex(PKG, List.of(RuleCodec.encode(rule))).evaluate(snapshot, rule);
        assertEquals(Map.of(rule.id(), List.of(4)), plan.targets());
        assertTrue(plan.previewTargets().isEmpty());
        assertEquals(1, plan.previewEvidenceCount());
        assertTrue(plan.incomplete().isEmpty());
        assertTrue(plan(page(ROOT, LIST), rule).targets().isEmpty());
        assertTrue(plan(page(ROOT, LIST, card(1, 0, 0), badge(2, 0),
                new Node(0, 1, "List", RESOURCE, "", "", null, false)), rule).targets().isEmpty());
    }
}
