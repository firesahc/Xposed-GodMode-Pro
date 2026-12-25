package com.firesahc.xposed.godmodepro.runtime.matching;

import com.firesahc.xposed.godmodepro.rule.Rule.*;
import com.firesahc.xposed.godmodepro.runtime.matching.ReferenceMatcher.Group;
import com.firesahc.xposed.godmodepro.runtime.matching.ReferenceMatcher.Result;
import com.firesahc.xposed.godmodepro.runtime.observation.WindowSnapshot;
import com.firesahc.xposed.godmodepro.runtime.observation.WindowSnapshot.Node;

import org.junit.Test;

import java.util.List;

import static com.firesahc.xposed.godmodepro.rule.Rule.Cardinality.*;
import static com.firesahc.xposed.godmodepro.rule.Rule.Mode.*;
import static com.firesahc.xposed.godmodepro.runtime.matching.ReferenceMatcher.Status.*;
import static org.junit.Assert.assertEquals;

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
        return new WindowSnapshot(PKG, Kind.ACTIVITY, HOST, "", "", "", List.of(nodes), true);
    }

    private static ElementSelector selector(String resource, TextCondition text, TextCondition description) {
        return new ElementSelector("Label", resource, text, description, null, "Root");
    }

    private static ElementRule hide(ElementSelector evidence, ElementSelector action, Cardinality count) {
        WindowSelector window = new WindowSelector(Kind.ACTIVITY, HOST, null, null, null, evidence);
        return new ElementRule("00000000-0000-4000-8000-000000000001", PKG, window, null, action, count, Target.ELEMENT);
    }

    @Test public void sharedObservationPreservesTargetsAndAmbiguityAcrossPermutations() {
        ElementRule all = hide(BANNER, ACTION, ALL);
        ElementRule unique = hide(null, ACTION, UNIQUE);
        ElementRule marker = hide(null, BANNER, UNIQUE);
        ElementRule byPath = hide(BANNER, new ElementSelector(null, BUTTON, null, null, List.of(3), null), UNIQUE);
        for (WindowSnapshot page : List.of(page(ROOT, LABEL, FIRST, SECOND), page(ROOT, SECOND, FIRST, LABEL))) {
            IndexedMatcher matcher = new IndexedMatcher(page);
            for (ElementRule rule : List.of(marker, unique, all, byPath, byPath, all, unique, marker)) {
                assertEquals(ReferenceMatcher.evaluate(rule, page), matcher.evaluate(rule));
            }
            assertEquals(new Group(0, AMBIGUOUS, 2, List.of()), matcher.evaluate(unique).groups().get(0));
            List<Integer> targets = matcher.evaluate(all).groups().get(0).targets();
            assertEquals(List.of(1, 3), targets.stream().map(i -> page.nodes().get(i).childIndex()).sorted()
                    .collect(java.util.stream.Collectors.toList()));
            int index = matcher.evaluate(byPath).groups().get(0).targets().get(0);
            assertEquals(SECOND, page.nodes().get(index));
        }
        assertEquals(NOT_MATCHED, new IndexedMatcher(page(ROOT, FIRST)).evaluate(all).window());
    }

    @Test public void selectorOnlyEntryMatchesTheElementStageWithoutWindowRuleConstruction() {
        WindowSnapshot snapshot = page(ROOT, LABEL, FIRST);
        ElementTargetSelector target = new ElementTargetSelector(
                new WindowSelector(Kind.ACTIVITY, HOST, null, null, null, BANNER),
                null, ACTION, UNIQUE, Target.ELEMENT);
        ElementRule fullRule = new ElementRule("00000000-0000-4000-8000-000000000001", PKG,
                target.window(), target.item(), target.element(), target.cardinality(), target.target());
        assertEquals(ReferenceMatcher.evaluate(fullRule, snapshot).summary(),
                new IndexedMatcher(snapshot).matchElement(target));
        assertEquals(ReferenceMatcher.matchElement(target, snapshot),
                new IndexedMatcher(snapshot).matchElement(target));
    }

    @Test public void authoringRequiresWindowEvidenceAndACompleteSnapshot() {
        var rule = hide(BANNER, ACTION, UNIQUE);
        var matching = page(ROOT, LABEL, FIRST);
        assertEquals(new IndexedMatcher(matching).evaluate(rule).summary(),
                ReferenceMatcher.locate(PKG, rule.selector(), matching));
        assertEquals(List.of(), ReferenceMatcher.locate(PKG, rule.selector(), page(ROOT, FIRST)).targets());
        var incomplete = new WindowSnapshot(PKG, Kind.ACTIVITY, HOST, "", "", "", matching.nodes(), false);
        assertEquals(INCOMPLETE, ReferenceMatcher.evaluate(rule, incomplete).window());
        assertEquals(ReferenceMatcher.evaluate(rule, incomplete).summary(),
                ReferenceMatcher.locate(PKG, rule.selector(), incomplete));
    }

    @Test public void unknownResourcesRemainPossibleUnlessAnotherPredicateExcludesThem() {
        Node unknown = node(4, null, "未知", "打开");
        WindowSnapshot page = page(ROOT, unknown, FIRST);
        IndexedMatcher matcher = new IndexedMatcher(page);
        for (Cardinality count : Cardinality.values()) {
            ElementRule rule = hide(null, ACTION, count);
            assertEquals(ReferenceMatcher.evaluate(rule, page), matcher.evaluate(rule));
            assertEquals(new Group(0, INCOMPLETE, 1, List.of()), matcher.evaluate(rule).groups().get(0));
        }
        ElementSelector prefix = selector(BUTTON, new TextCondition(PREFIX, "消息"), null);
        assertEquals(List.of(2), matcher.evaluate(hide(null, prefix, UNIQUE)).groups().get(0).targets());
        assertEquals(INCOMPLETE, matcher.evaluate(hide(ACTION, ACTION, ALL)).groups().get(0).status());
        assertEquals(INCOMPLETE, matcher.evaluate(hide(selector(MARKER, null, null), ACTION, ALL)).window());
        assertEquals(NOT_MATCHED, matcher.evaluate(hide(BANNER, ACTION, ALL)).window());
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
                        ElementRule rule = hide(BANNER, choice, UNIQUE);
                        Result expected = ReferenceMatcher.evaluate(rule, page);
                        assertEquals(expected, matcher.evaluate(rule));
                    }
                }
                Group group = matcher.evaluate(hide(BANNER, selector(BUTTON, text, description), UNIQUE)).groups().get(0);
                if (node == FIRST) assertEquals(MATCHED, group.status());
                if (node == SECOND) assertEquals(mode == PREFIX || mode == CONTAINS ? MATCHED : NOT_MATCHED, group.status());
                if ("打开".equals(node.text())) assertEquals(NOT_MATCHED, group.status());
            }
        }
    }
}
