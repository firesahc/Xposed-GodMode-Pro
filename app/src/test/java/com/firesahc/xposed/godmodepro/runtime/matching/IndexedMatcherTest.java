package com.firesahc.xposed.godmodepro.runtime.matching;

import com.firesahc.xposed.godmodepro.rule.Rule.*;
import com.firesahc.xposed.godmodepro.runtime.matching.ReferenceMatcher.Group;
import com.firesahc.xposed.godmodepro.runtime.matching.ReferenceMatcher.Result;
import com.firesahc.xposed.godmodepro.runtime.observation.WindowSnapshot;
import com.firesahc.xposed.godmodepro.runtime.observation.WindowSnapshot.Node;

import org.junit.Test;

import java.util.List;

import static com.firesahc.xposed.godmodepro.rule.Rule.Mode.*;
import static com.firesahc.xposed.godmodepro.runtime.matching.ReferenceMatcher.Status.*;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class IndexedMatcherTest {
    private static final String PKG = "example.app";
    private static final String HOST = PKG + "/.Main";
    private static final String BUTTON = PKG + ":id/action";
    private static final String MARKER = PKG + ":id/banner";
    private static final Node ROOT = new Node(-1, -1, "Root", BUTTON, "消息1", "打开", null, false);
    private static final Node LABEL = node(0, MARKER, "通知", "");
    private static final Node FIRST = node(1, BUTTON, "消息1", "打开");
    private static final Node SECOND = node(3, BUTTON, "消息2", "打开");
    private static final ElementSelector ACTION = selector(BUTTON, null, null);
    private static final ElementSelector BANNER = selector(MARKER, new TextCondition(EXACT, "通知"), null);

    private static Node node(int position, String resource, String text, String description) {
        return new Node(0, position, "Label", resource, text, description, null, false);
    }

    private static WindowSnapshot page(Node... nodes) {
        return new WindowSnapshot(PKG, Kind.ACTIVITY, HOST, "", List.of(nodes), true);
    }

    private static ElementSelector selector(String resource, TextCondition text, TextCondition description) {
        return new ElementSelector("Label", resource, text, description, null, "Root");
    }

    private static ElementRule hide(ElementSelector evidence, ElementSelector action) {
        WindowSelector window = new WindowSelector(Kind.ACTIVITY, HOST, null,
                evidence == null ? List.of() : List.of(new ElementConditions(evidence, null)));
        return new ElementRule("00000000-0000-4000-8000-000000000001", PKG, window, null, action, Target.ELEMENT);
    }

    private static ElementRule guardedBy(ElementSelector condition) {
        var rule = hide(null, ACTION);
        var selector = new ElementTargetSelector(rule.window(), null, new ElementConditions(ACTION, condition), Target.ELEMENT);
        return new ElementRule(rule.id(), PKG, selector, rule.operation());
    }

    private static Group compare(WindowSnapshot page, ElementSelector condition) {
        ElementRule rule = guardedBy(condition);
        var indexed = new IndexedMatcher(page);
        var result = ReferenceMatcher.evaluate(rule, page);
        assertEquals(result, indexed.evaluate(rule));
        assertEquals(result.summary(), indexed.matchElement(rule.selector()));
        assertEquals(result.summary(), ReferenceMatcher.locate(PKG, rule.selector(), page));
        return result.groups().get(0);
    }

    private static final ElementSelector BADGE = new ElementSelector("Badge", MARKER,
            new TextCondition(EXACT, "广告"), null, null, null);

    private static Node badge(int parent, int position, String resource) {
        return new Node(parent, position, "Badge", resource, "广告", "", null, false);
    }

    private static void checkWindow(WindowSnapshot snapshot, ElementSelector child, ReferenceMatcher.Status status) {
        var conditions = new ElementConditions(ACTION, child);
        var window = new WindowSelector(Kind.ACTIVITY, HOST, null, List.of(conditions));
        var rule = hide(null, ACTION);
        var selector = new ElementTargetSelector(window, null, conditions, Target.ELEMENT);
        var full = new ElementRule(rule.id(), PKG, selector, rule.operation());
        var expected = ReferenceMatcher.evaluate(full, snapshot);
        assertEquals(status, expected.window());
        assertEquals(expected, new IndexedMatcher(snapshot).evaluate(full));
        assertEquals(expected.summary(), ReferenceMatcher.locate(PKG, selector, snapshot));
        if (status == MATCHED) assertEquals(compare(snapshot, child), expected.groups().get(0));
        else assertTrue(expected.groups().isEmpty());
    }

    @Test public void twoFeaturesRequireDistinctNodesButNeitherMustBeUnique() {
        var marker = new ElementConditions(selector(MARKER, null, null), null);
        var text = new ElementConditions(selector(null, new TextCondition(EXACT, "通知"), null), null);
        var window = new WindowSelector(Kind.ACTIVITY, HOST, null, List.of(marker, text));
        var rule = new ElementRule(hide(null, ACTION).id(), PKG, window, null, ACTION, Target.ELEMENT);
        var both = node(1, MARKER, "通知", "");
        var idOnly = node(2, MARKER, "其他", "");
        var textOnly = node(2, "", "通知", "");
        assertWindow(rule, NOT_MATCHED, ROOT, both);
        assertWindow(rule, NOT_MATCHED, ROOT, idOnly);
        assertWindow(rule, NOT_MATCHED, ROOT, textOnly);
        assertWindow(rule, MATCHED, ROOT, both, idOnly);
        assertWindow(rule, MATCHED, ROOT, both, textOnly);
        assertWindow(rule, MATCHED, ROOT, both, node(2, MARKER, "通知", ""));
        assertWindow(rule, INCOMPLETE, ROOT, both, node(2, null, "其他", ""));
        assertWindow(rule, INCOMPLETE, ROOT, both, node(2, "", null, ""));
        assertWindow(rule, MATCHED, ROOT, both, idOnly, node(3, null, null, ""));
        assertWindow(rule, NOT_MATCHED, ROOT, node(1, null, "其他", ""));
    }

    private static void assertWindow(ElementRule rule, ReferenceMatcher.Status expected, Node... nodes) {
        var snapshot = page(nodes);
        var result = ReferenceMatcher.evaluate(rule, snapshot);
        assertEquals(expected, result.window());
        assertEquals(result, new IndexedMatcher(snapshot).evaluate(rule));
        assertEquals(result.summary(), ReferenceMatcher.locate(PKG, rule.selector(), snapshot));
    }

    @Test public void windowMarkerRequiresLocalEvidenceButDoesNotRequireUniqueOrExhaustiveHits() {
        var first = badge(1, 0, MARKER);
        var duplicate = badge(1, 1, MARKER);
        var second = badge(2, 0, MARKER);
        var unknown = badge(2, 0, null);
        checkWindow(page(ROOT, FIRST, SECOND, first, duplicate, second), BADGE, MATCHED);
        checkWindow(page(ROOT, FIRST, SECOND, first, unknown), BADGE, MATCHED);
        checkWindow(page(ROOT, FIRST, SECOND, unknown), BADGE, INCOMPLETE);
        checkWindow(page(ROOT, FIRST, badge(0, 2, MARKER)), BADGE, NOT_MATCHED);
        checkWindow(page(ROOT, FIRST), ACTION, NOT_MATCHED);
    }

    @Test public void strictDescendantExistenceFiltersBeforeUniquenessAndCountsOnlyTargets() {
        Node first = badge(1, 0, MARKER);
        Node duplicate = badge(1, 1, MARKER);
        Node unknown = badge(1, 2, null);
        Node second = badge(2, 0, MARKER);
        var onlyFirst = page(ROOT, FIRST, SECOND, first, duplicate, unknown);
        assertEquals(new Group(ReferenceMatcher.Unit.WINDOW, 0, MATCHED, 1, List.of(1)), compare(onlyFirst, BADGE));
        assertEquals(AMBIGUOUS, compare(page(ROOT, FIRST, SECOND, first, second), BADGE).status());
        assertEquals(NOT_MATCHED, compare(page(ROOT, FIRST, badge(0, 2, MARKER)), BADGE).status());
        assertEquals(NOT_MATCHED, compare(page(ROOT, FIRST), ACTION).status());
        assertEquals(INCOMPLETE, compare(page(ROOT, FIRST, SECOND, unknown, second), BADGE).status());
        Node unknownTarget = node(1, null, "", "");
        assertEquals(INCOMPLETE, compare(page(ROOT, unknownTarget, SECOND, first, second), BADGE).status());
        assertEquals(List.of(2), compare(page(ROOT, unknownTarget, SECOND, second), BADGE).targets());
    }

    @Test public void fullDepthRequiresAnExplicitPathToDisambiguateAncestors() {
        var nodes = new Node[WindowSnapshot.MAX_NODES];
        nodes[0] = ROOT;
        for (int i = 1; i < nodes.length - 1; i++)
            nodes[i] = new Node(i - 1, 0, "Box", "", "", "", null, false);
        nodes[nodes.length - 1] = badge(nodes.length - 2, 0, MARKER);
        var snapshot = page(nodes);
        var box = new ElementSelector("Box", null, null, null, null, null);
        var window = hide(null, ACTION).window();
        var all = new ElementTargetSelector(window, null, new ElementConditions(box, BADGE), Target.ELEMENT);
        var indexed = new IndexedMatcher(snapshot);
        assertEquals(nodes.length - 2, indexed.matchElement(all).evidenceCount());
        assertTrue(indexed.matchElement(all).targets().isEmpty());
        var path = new ElementSelector("Badge", MARKER, null, null, java.util.Collections.nCopies(64, 0), "Box");
        var one = new ElementTargetSelector(window, null, new ElementConditions(box, path), Target.ELEMENT);
        assertEquals(List.of(nodes.length - 65), indexed.matchElement(one).targets());
    }

    @Test public void markerPathStartsAtTargetAndCannotCrossAnIndependentList() {
        var path = new ElementSelector("Badge", MARKER, null, null, List.of(4, 3), "Row");
        Node row = new Node(1, 4, "Row", "", "", "", null, false);
        Node marker = badge(2, 3, MARKER);
        var ordinary = page(ROOT, FIRST, row, marker);
        assertEquals(List.of(1), compare(ordinary, path).targets());
        checkWindow(ordinary, path, MATCHED);
        checkWindow(page(ROOT, FIRST, row, badge(2, 0, MARKER)), path, NOT_MATCHED);
        assertEquals(NOT_MATCHED, compare(page(ROOT, FIRST, row, badge(2, 0, MARKER)), path).status());
        assertTrue(ReferenceMatcher.matchesEvidence(ordinary, 3, 1, path));
        assertFalse(ReferenceMatcher.matchesEvidence(ordinary, 3, 0, path));
        assertFalse(ReferenceMatcher.within(ordinary, 1, 1));
        for (boolean observed : List.of(false, true)) {
            Node list = new Node(1, 4, "Row", "", "", "", null, false, !observed);
            Node item = new Node(2, 3, "Badge", MARKER, "广告", "", null, observed);
            var nested = page(ROOT, FIRST, list, item, badge(3, 1, MARKER));
            checkWindow(nested, BADGE, NOT_MATCHED);
            checkWindow(nested, path, NOT_MATCHED);
            assertEquals(NOT_MATCHED, compare(nested, BADGE).status());
            assertEquals(NOT_MATCHED, compare(nested, path).status());
            assertFalse(ReferenceMatcher.within(nested, 2, 1));
            assertFalse(ReferenceMatcher.within(nested, 3, 1));
            assertTrue(ReferenceMatcher.matchesEvidence(nested, 4, 3, BADGE));
            assertTrue(ReferenceMatcher.matchesEvidence(nested, 4, 0, BADGE));
        }
    }

    @Test public void sharedObservationPreservesTargetsAndAmbiguityAcrossPermutations() {
        ElementRule guarded = hide(BANNER, ACTION);
        ElementRule unique = hide(null, ACTION);
        ElementRule marker = hide(null, BANNER);
        ElementRule byPath = hide(BANNER, new ElementSelector(null, BUTTON, null, null, List.of(3), null));
        for (WindowSnapshot page : List.of(page(ROOT, LABEL, FIRST, SECOND), page(ROOT, SECOND, FIRST, LABEL))) {
            IndexedMatcher matcher = new IndexedMatcher(page);
            for (ElementRule rule : List.of(marker, unique, guarded, byPath, byPath, guarded, unique, marker)) {
                assertEquals(ReferenceMatcher.evaluate(rule, page), matcher.evaluate(rule));
            }
            assertEquals(new Group(ReferenceMatcher.Unit.WINDOW, 0, AMBIGUOUS, 2, List.of()), matcher.evaluate(unique).groups().get(0));
            assertEquals(AMBIGUOUS, matcher.evaluate(guarded).groups().get(0).status());
            int index = matcher.evaluate(byPath).groups().get(0).targets().get(0);
            assertEquals(SECOND, page.nodes().get(index));
        }
        assertEquals(NOT_MATCHED, new IndexedMatcher(page(ROOT, FIRST)).evaluate(guarded).window());
    }

    @Test public void selectorOnlyEntryMatchesTheElementStageWithoutWindowRuleConstruction() {
        WindowSnapshot snapshot = page(ROOT, LABEL, FIRST);
        ElementTargetSelector target = new ElementTargetSelector(
                new WindowSelector(Kind.ACTIVITY, HOST, null, List.of(new ElementConditions(BANNER, null))),
                null, new ElementConditions(ACTION, null), Target.ELEMENT);
        ElementRule fullRule = new ElementRule("00000000-0000-4000-8000-000000000001", PKG,
                target, new Remove(false));
        assertEquals(ReferenceMatcher.evaluate(fullRule, snapshot).summary(),
                new IndexedMatcher(snapshot).matchElement(target));
        assertEquals(ReferenceMatcher.matchElement(target, snapshot),
                new IndexedMatcher(snapshot).matchElement(target));
    }

    @Test public void authoringRequiresWindowEvidenceAndACompleteSnapshot() {
        var rule = hide(BANNER, ACTION);
        var matching = page(ROOT, LABEL, FIRST);
        assertEquals(new IndexedMatcher(matching).evaluate(rule).summary(),
                ReferenceMatcher.locate(PKG, rule.selector(), matching));
        assertEquals(List.of(), ReferenceMatcher.locate(PKG, rule.selector(), page(ROOT, FIRST)).targets());
        var incomplete = new WindowSnapshot(PKG, Kind.ACTIVITY, HOST, "", matching.nodes(), false);
        assertEquals(INCOMPLETE, ReferenceMatcher.evaluate(rule, incomplete).window());
        assertEquals(ReferenceMatcher.evaluate(rule, incomplete).summary(),
                ReferenceMatcher.locate(PKG, rule.selector(), incomplete));
    }

    @Test public void unknownResourcesRemainPossibleUnlessAnotherPredicateExcludesThem() {
        Node unknown = node(4, null, "未知", "打开");
        WindowSnapshot page = page(ROOT, unknown, FIRST);
        IndexedMatcher matcher = new IndexedMatcher(page);
        ElementRule rule = hide(null, ACTION);
        assertEquals(ReferenceMatcher.evaluate(rule, page), matcher.evaluate(rule));
        assertEquals(new Group(ReferenceMatcher.Unit.WINDOW, 0, INCOMPLETE, 1, List.of()), matcher.evaluate(rule).groups().get(0));
        ElementSelector prefix = selector(BUTTON, new TextCondition(PREFIX, "消息"), null);
        assertEquals(List.of(2), matcher.evaluate(hide(null, prefix)).groups().get(0).targets());
        assertEquals(INCOMPLETE, matcher.evaluate(hide(ACTION, ACTION)).groups().get(0).status());
        assertEquals(INCOMPLETE, matcher.evaluate(hide(selector(MARKER, null, null), ACTION)).window());
        assertEquals(NOT_MATCHED, matcher.evaluate(hide(BANNER, ACTION)).window());
    }

    @Test public void independentTextAndDescriptionModesHaveTheSameResultsWithAndWithoutIndex() {
        for (Node node : List.of(FIRST, SECOND, node(4, BUTTON, "打开", "消息1"),
                node(4, BUTTON, null, "打开"), node(4, BUTTON, "消息1", null))) {
            WindowSnapshot page = page(ROOT, LABEL, node);
            IndexedMatcher matcher = new IndexedMatcher(page);
            for (Mode mode : Mode.values()) {
                TextCondition text = new TextCondition(mode, switch (mode) {
                    case EXACT -> "消息1";
                    case CONTAINS -> "息";
                    case PREFIX -> "消息";
                    case SUFFIX -> "1";
                });
                TextCondition description = new TextCondition(mode, mode == EXACT ? "打开" : mode == PREFIX ? "打" : "开");
                for (String resource : List.of(BUTTON, MARKER)) {
                    for (ElementSelector choice : List.of(selector(resource, text, description),
                            selector(resource, null, description), selector(resource, text, null),
                            selector(null, text, description))) {
                        ElementRule rule = hide(BANNER, choice);
                        Result expected = ReferenceMatcher.evaluate(rule, page);
                        assertEquals(expected, matcher.evaluate(rule));
                    }
                }
                Group group = matcher.evaluate(hide(BANNER, selector(BUTTON, text, description))).groups().get(0);
                if (node == FIRST) assertEquals(MATCHED, group.status());
                if (node == SECOND) assertEquals(mode == PREFIX || mode == CONTAINS ? MATCHED : NOT_MATCHED, group.status());
                if ("打开".equals(node.text())) assertEquals(NOT_MATCHED, group.status());
            }
        }
    }
}
