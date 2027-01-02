package com.firesahc.xposed.godmodepro.runtime.matching;

import com.firesahc.xposed.godmodepro.rule.Rule.*;
import com.firesahc.xposed.godmodepro.runtime.matching.ReferenceMatcher.Group;
import com.firesahc.xposed.godmodepro.runtime.matching.ReferenceMatcher.Result;
import com.firesahc.xposed.godmodepro.runtime.observation.WindowSnapshot;
import com.firesahc.xposed.godmodepro.runtime.observation.WindowSnapshot.Node;

import org.junit.Test;

import java.util.List;

import static com.firesahc.xposed.godmodepro.rule.Rule.Target.*;
import static com.firesahc.xposed.godmodepro.runtime.matching.ReferenceMatcher.Status.*;
import static com.firesahc.xposed.godmodepro.runtime.matching.ReferenceMatcher.evaluate;
import static com.firesahc.xposed.godmodepro.runtime.matching.ReferenceMatcher.Unit.*;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class ReferenceMatcherTest {
    private static final String ID = "00000000-0000-4000-8000-000000000001";
    private static final String PKG = "example.app";
    private static final String HOST = PKG + "/.Main";
    private static final WindowSelector PAGE = new WindowSelector(Kind.ACTIVITY, HOST, null, List.of());
    private static final Node ROOT = new Node(-1, -1, "Root", "", "广告", "", null, false);
    private static final ElementSelector AD = new ElementSelector("Label", null, exact("广告"), null, null, null);
    private static final ElementSelector FEED = new ElementSelector("RecyclerView", PKG + ":id/feed", null, null, null, null);

    private static TextCondition exact(String value) {
        return new TextCondition(Mode.EXACT, value);
    }

    private static Node label(int parent, int position, String text) {
        return new Node(parent, position, "Label", "", text, "", null, false);
    }

    private static WindowSnapshot panel(Kind kind, String label, boolean complete) {
        return new WindowSnapshot(PKG, kind, HOST, "Panel",
                List.of(ROOT, label(0, 0, "检查更新"), label(0, 1, "广告"), label(0, 2, label)), complete);
    }

    private static WindowSnapshot page(Node... nodes) {
        return new WindowSnapshot(PKG, Kind.ACTIVITY, HOST, "", List.of(nodes), true);
    }

    private static ElementRule hide(ElementSelector selector) {
        return new ElementRule(ID, PKG, PAGE, null, selector, ELEMENT);
    }

    private static ElementConditions feature(String value) {
        return new ElementConditions(new ElementSelector("Label", null, exact(value), null, null, null), null);
    }

    @Test public void sameLayoutDoesNotOverrideDialogIdentityOrSelectedContent() {
        WindowRule close = new WindowRule(ID, PKG, new WindowSelector(Kind.DIALOG, HOST, "Panel",
                List.of(feature("版本更新"), feature("检查更新"))));
        assertEquals(new Result(MATCHED, List.of()), evaluate(close, panel(Kind.DIALOG, "版本更新", true)));
        assertEquals(NOT_MATCHED, evaluate(close, panel(Kind.DIALOG, "删除确认", true)).window());
        assertEquals(NOT_MATCHED, evaluate(close, panel(Kind.POPUP, "版本更新", true)).window());
        assertEquals(UNAVAILABLE, evaluate(close, panel(null, "版本更新", true)).window());
        assertEquals(INCOMPLETE, evaluate(close, panel(Kind.DIALOG, "版本更新", false)).window());
    }

    @Test public void selectedContentIsIndependentOfLanguageAndHiddenTarget() {
        for (String value : List.of("加载中…", "Loading...", "確認", "OK", "Chargement", "123")) {
            var window = new WindowSelector(Kind.POPUP, HOST, "Panel",
                    List.of(feature("检查更新"), feature(value)));
            var close = new WindowRule(ID, PKG, window);
            var snapshot = panel(Kind.POPUP, value, true);
            assertEquals(MATCHED, evaluate(close, snapshot).window());
            assertEquals(NOT_MATCHED, evaluate(close, panel(Kind.POPUP, "", true)).window());
            assertEquals(INCOMPLETE, evaluate(close, panel(Kind.POPUP, null, true)).window());
            ElementRule hide = new ElementRule(ID, PKG, window, null, AD, ELEMENT);
            assertEquals(List.of(2), evaluate(hide, snapshot).groups().get(0).targets());
            var other = new WindowSnapshot(PKG, Kind.POPUP, HOST, "Panel",
                    List.of(ROOT, label(0, 0, "广告"), label(0, 1, value)), true);
            assertEquals(new Result(NOT_MATCHED, List.of()), evaluate(hide, other));
        }
    }

    @Test public void uniquenessRequiresCompleteScopeAndDoesNotCountWindowRoot() {
        WindowSnapshot duplicates = page(ROOT, label(0, 1, "广告"), label(0, 3, " 广告 "));
        assertEquals(List.of(new Group(WINDOW, 0, AMBIGUOUS, 2, List.of())),
                evaluate(hide(AD), duplicates).groups());
        WindowSnapshot unreadable = page(ROOT, label(0, 1, "广告"), label(0, 3, null));
        WindowSnapshot truncated = new WindowSnapshot(PKG, Kind.ACTIVITY, HOST, "",
                List.of(ROOT, label(0, 1, "广告")), false);
        assertEquals(new Result(INCOMPLETE, List.of()), evaluate(hide(AD), truncated));
        assertEquals(List.of(new Group(WINDOW, 0, INCOMPLETE, 1, List.of())),
                evaluate(hide(AD), unreadable).groups());
    }

    @Test public void originalIndicesAndIndependentTextConditionsAreMandatory() {
        WindowSnapshot snapshot = page(ROOT, label(0, 0, null),
                new Node(0, 3, "Box", "", "", "", null, false),
                new Node(2, 1, "Label", "", "消息 4", "打开消息", null, false));
        ElementSelector path = new ElementSelector(null, null, null, null, List.of(3), null);
        assertEquals(List.of(2), evaluate(hide(path), snapshot).groups().get(0).targets());
        ElementSelector missing = new ElementSelector(null, null, null, null, List.of(1), null);
        assertEquals(NOT_MATCHED, evaluate(hide(missing), snapshot).groups().get(0).status());
        ElementSelector combined = new ElementSelector("Label", null,
                new TextCondition(Mode.PREFIX, "消息"), new TextCondition(Mode.SUFFIX, "消息"), null, "Box");
        assertEquals(List.of(3), evaluate(hide(combined), snapshot).groups().get(0).targets());
        ElementSelector swapped = new ElementSelector("Label", null, exact("打开消息"), null, null, "Box");
        assertEquals(NOT_MATCHED, evaluate(hide(swapped), snapshot).groups().get(0).status());
    }

    private static Node feed(int parent, int position) {
        return new Node(parent, position, "RecyclerView", PKG + ":id/feed", "", "", null, false);
    }

    private static Node item(int parent, int position, Integer type) {
        return new Node(parent, position, "Card", "", "", "", type, true);
    }

    private static ElementRule items(ItemScope scope, Target target) {
        return new ElementRule(ID, PKG, PAGE, scope, AD, target);
    }

    private static Node box(int parent, int position) {
        return new Node(parent, position, "Box", PKG + ":id/box", "", "", null, false);
    }

    private static void assertMatches(WindowSnapshot snapshot, ItemScope scope, ElementConditions conditions,
                                      Target target, Group... expected) {
        var selector = new ElementTargetSelector(PAGE, scope, conditions, target);
        var rule = new ElementRule(ID, PKG, selector, new Remove(false));
        var result = new Result(MATCHED, List.of(expected));
        assertEquals(result, evaluate(rule, snapshot));
        assertEquals(result, new IndexedMatcher(snapshot).evaluate(rule));
        assertEquals(result.summary(), ReferenceMatcher.locate(PKG, selector, snapshot));
    }

    @Test public void onlyTheSelectedElementsDescendantsQualifyBeforeTargetMapping() {
        var snapshot = page(ROOT, feed(0, 0),
                item(1, 0, 0), box(2, 0), label(3, 0, "广告"), label(3, 1, "广告"),
                box(2, 1), label(6, 0, "普通"),
                item(1, 1, 0), box(8, 0), label(8, 1, "广告"));
        var self = new ElementSelector("Box", PKG + ":id/box", null, null, null, null);
        var conditions = new ElementConditions(self, AD);
        var scope = new ItemScope(FEED, "Card", 0);
        var sibling = new Group(CARD, 8, NOT_MATCHED, 0, List.of());
        assertMatches(snapshot, null, conditions, ELEMENT, new Group(WINDOW, 0, MATCHED, 1, List.of(3)));
        assertMatches(snapshot, scope, conditions, ELEMENT, new Group(CARD, 2, MATCHED, 1, List.of(3)), sibling);
        assertMatches(snapshot, scope, conditions, ITEM_ROOT, new Group(CARD, 2, MATCHED, 1, List.of(2), 3), sibling);
    }

    @Test public void ambiguousAndUnreadableDescendantsOnlyBlockTheirOwnCard() {
        var snapshot = page(ROOT, feed(0, 0),
                item(1, 0, 0), box(2, 0), label(3, 0, "广告"), box(2, 1), label(5, 0, "广告"),
                item(1, 1, 0), box(7, 0), label(8, 0, "广告"), box(7, 1), label(10, 0, null),
                item(1, 2, 0), box(12, 0), label(13, 0, null), label(13, 1, "广告"));
        var self = new ElementSelector("Box", null, null, null, null, null);
        var conditions = new ElementConditions(self, AD);
        for (Target target : List.of(ELEMENT, ITEM_ROOT)) {
            assertMatches(snapshot, new ItemScope(FEED, "Card", 0), conditions, target,
                    new Group(CARD, 2, AMBIGUOUS, 2, List.of()),
                    new Group(CARD, 7, INCOMPLETE, 1, List.of()),
                    target == ELEMENT ? new Group(CARD, 12, MATCHED, 1, List.of(13))
                            : new Group(CARD, 12, MATCHED, 1, List.of(12), 13));
        }
    }

    @Test public void pathsStartAtCardThenCandidateAndNeverCrossNestedLists() {
        var snapshot = page(ROOT, feed(0, 0),
                item(1, 0, 0), box(2, 4), box(3, 2), label(4, 3, "广告"),
                item(1, 1, 0), box(6, 4), new Node(7, 2, "List", "", "", "", null, false, true),
                label(8, 3, "广告"),
                item(1, 2, 0), box(10, 4), box(11, 2), label(12, 1, "广告"));
        var self = new ElementSelector("Box", null, null, null, List.of(4), null);
        var child = new ElementSelector("Label", null, exact("广告"), null, List.of(2, 3), null);
        var scope = new ItemScope(FEED, "Card", 0);
        var first = new Group(CARD, 2, MATCHED, 1, List.of(2), 3);
        var nested = new Group(CARD, 6, NOT_MATCHED, 0, List.of());
        assertMatches(snapshot, scope, new ElementConditions(self, child), ITEM_ROOT, first, nested,
                new Group(CARD, 10, NOT_MATCHED, 0, List.of()));
        assertMatches(snapshot, scope, new ElementConditions(self, AD), ITEM_ROOT, first, nested,
                new Group(CARD, 10, MATCHED, 1, List.of(10), 11));
    }

    @Test public void countEvidencePerItemBeforeMappingToCard() {
        WindowSnapshot snapshot = page(ROOT, feed(0, 0),
                item(1, 0, 0), label(2, 0, "广告"),
                item(1, 1, 0), label(4, 0, "广告"),
                item(1, 2, 0), label(6, 0, "广告"), label(6, 1, "广告"));
        ItemScope scope = new ItemScope(FEED, "Card", 0);
        Group first = new Group(CARD, 2, MATCHED, 1, List.of(2), 3);
        Group second = new Group(CARD, 4, MATCHED, 1, List.of(4), 5);
        assertEquals(List.of(first, second, new Group(CARD, 6, AMBIGUOUS, 2, List.of())),
                evaluate(items(scope, ITEM_ROOT), snapshot).groups());
        assertEquals(List.of(3, 5), evaluate(items(scope, ITEM_ROOT), snapshot).summary().mappedAnchors());
        var summary = evaluate(items(scope, ELEMENT), snapshot).summary();
        assertEquals(List.of(3, 5), summary.targets());
        assertEquals(3, summary.attachedItemCount());
        assertEquals(3, summary.eligibleItemCount());
        assertEquals(4, summary.evidenceCount());
        assertEquals(1, summary.ambiguousGroups());
    }

    @Test public void zeroIsARealTypeAndRelativePathsStartAtEachItem() {
        WindowSnapshot snapshot = page(ROOT, feed(0, 0),
                item(1, 0, 1), label(2, 3, "广告"),
                item(1, 1, null), label(4, 3, "广告"),
                item(1, 2, 0), label(6, 3, "普通"));
        ItemScope scope = new ItemScope(FEED, "Card", 0);
        assertEquals(List.of(new Group(EXCLUDED_CARD, 2, NOT_MATCHED, 0, List.of()),
                        new Group(EXCLUDED_CARD, 4, INCOMPLETE, 0, List.of()), new Group(CARD, 6, NOT_MATCHED, 0, List.of())),
                evaluate(items(scope, ITEM_ROOT), snapshot).groups());
        ElementSelector relative = new ElementSelector("Label", null, null, null, List.of(3), null);
        ElementRule rule = new ElementRule(ID, PKG, PAGE, scope, relative, ELEMENT);
        var summary = evaluate(rule, snapshot).summary();
        assertEquals(List.of(7), summary.targets());
        assertEquals(3, summary.attachedItemCount());
        assertEquals(1, summary.eligibleItemCount());
        assertEquals(1, summary.incompleteGroups());
    }

    @Test public void cardRootCannotBeUsedAsAnImplicitAnchor() {
        WindowSnapshot snapshot = page(ROOT, feed(0, 0),
                new Node(1, 0, "Card", "", "广告", "", 0, true), label(2, 0, "普通"));
        ElementSelector anchor = new ElementSelector("Card", null, exact("广告"), null, null, null);
        var rule = new ElementRule(ID, PKG, PAGE, new ItemScope(FEED, "Card", 0), anchor, ITEM_ROOT);
        assertTrue(ReferenceMatcher.locate(PKG, rule.selector(), snapshot).targets().isEmpty());
    }

    @Test public void cannotPublishFeedRulesWithoutCardIdentityOrAnchor() {
        WindowSnapshot snapshot = page(ROOT, feed(0, 0), item(1, 0, 0), label(2, 0, "广告"));
        for (ItemScope scope : List.of(new ItemScope(FEED, null, 0), new ItemScope(FEED, "Card", null),
                new ItemScope(new ElementSelector("RecyclerView", null, null, null, null, null), "Card", 0))) {
            assertThrows(IllegalArgumentException.class,
                    () -> ReferenceMatcher.locate(PKG, items(scope, ELEMENT).selector(), snapshot));
        }
        var weak = new ElementSelector("Label", null, null, null, null, null);
        var selector = new ElementTargetSelector(PAGE, new ItemScope(FEED, "Card", 0), new ElementConditions(weak, null), ELEMENT);
        assertThrows(IllegalArgumentException.class, () -> ReferenceMatcher.locate(PKG, selector, snapshot));
    }

    @Test public void nestedContainerCannotFollowARecycledOuterSlot() {
        var outer = new Node(0, 0, "RecyclerView", PKG + ":id/outer", "", "", null, false);
        var path = new ElementSelector("RecyclerView", FEED.resource(), null, null, List.of(0, 0, 1), null);
        for (String content : List.of("first", "replacement")) {
            var snapshot = page(ROOT, outer, item(1, 0, 0), label(2, 0, content),
                    feed(2, 1), item(4, 0, 0), label(5, 0, "广告"));
            for (ElementSelector container : List.of(FEED, path)) {
                assertEquals(UNAVAILABLE, ReferenceMatcher.containerStatus(container, snapshot));
                var rule = items(new ItemScope(container, "Card", 0), ITEM_ROOT);
                assertTrue(evaluate(rule, snapshot).summary().targets().isEmpty());
                assertTrue(new IndexedMatcher(snapshot).evaluate(rule).summary().targets().isEmpty());
            }
        }
    }

    @Test public void nestedItemsAreNeverEvidenceForOuterCards() {
        WindowSnapshot snapshot = page(ROOT, feed(0, 0), item(1, 0, 0),
                feed(2, 0), item(3, 0, 0), label(4, 0, "广告"));
        ItemScope ambiguous = new ItemScope(FEED, "Card", 0);
        assertEquals(List.of(new Group(CONTAINER, 0, AMBIGUOUS, 2, List.of())),
                evaluate(items(ambiguous, ITEM_ROOT), snapshot).groups());
        var summary = evaluate(items(ambiguous, ITEM_ROOT), snapshot).summary();
        assertTrue(summary.containerAmbiguous());
        assertEquals(0, summary.evidenceCount());
        assertEquals(0, summary.ambiguousGroups());
        assertEquals(AMBIGUOUS, ReferenceMatcher.containerStatus(FEED, snapshot));
        ElementSelector outer = new ElementSelector("RecyclerView", FEED.resource(), null, null, List.of(0), null);
        assertEquals(List.of(new Group(CARD, 2, NOT_MATCHED, 0, List.of())),
                evaluate(items(new ItemScope(outer, "Card", 0), ITEM_ROOT), snapshot).groups());
    }

    @Test public void explicitListsWithoutHoldersSeparateBothDirectionsButNotWindowSearch() {
        var inner = new Node(2, 0, "ListView", "", "", "", null, false, true);
        var snap = page(ROOT, feed(0, 0), item(1, 0, 0), inner, label(3, 0, "广告"));
        var outer = new Node(0, 0, "ListView", "", "", "", null, false, true);
        var nested = page(ROOT, outer, feed(1, 0), item(2, 0, 0), label(3, 0, "广告"));
        var dual = page(ROOT, feed(0, 0), new Node(1, 0, "Card", "", "", "", 0, true, true),
                label(2, 0, "广告"));
        var scope = new ItemScope(FEED, "Card", 0);
        for (var sample : List.of(snap, nested, dual)) {
            assertEquals(List.of(sample.nodes().size() - 1), evaluate(hide(AD), sample).summary().targets());
            for (var target : Target.values()) {
                var rule = items(scope, target);
                assertTrue(evaluate(rule, sample).summary().targets().isEmpty());
                assertTrue(new IndexedMatcher(sample).evaluate(rule).summary().targets().isEmpty());
            }
        }
        assertEquals(UNAVAILABLE, ReferenceMatcher.containerStatus(FEED, nested));
        var mixed = page(ROOT, feed(0, 0), item(1, 0, 0), inner, label(3, 0, "广告"), label(2, 1, "广告"));
        var card = evaluate(items(scope, ITEM_ROOT), mixed).summary();
        assertEquals(List.of(2), card.targets());
        assertEquals(List.of(5), card.mappedAnchors());
        assertEquals(card.mappedAnchors(), evaluate(items(scope, ELEMENT), mixed).summary().targets());
    }
}
