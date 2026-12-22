package com.firesahc.xposed.godmodepro.runtime.matching;

import com.firesahc.xposed.godmodepro.rule.Rule.*;
import com.firesahc.xposed.godmodepro.runtime.matching.ReferenceMatcher.Group;
import com.firesahc.xposed.godmodepro.runtime.matching.ReferenceMatcher.Result;
import com.firesahc.xposed.godmodepro.runtime.observation.WindowSnapshot;
import com.firesahc.xposed.godmodepro.runtime.observation.WindowSnapshot.Node;

import org.junit.Test;

import java.util.List;

import static com.firesahc.xposed.godmodepro.rule.Rule.Cardinality.*;
import static com.firesahc.xposed.godmodepro.rule.Rule.Target.*;
import static com.firesahc.xposed.godmodepro.runtime.matching.ReferenceMatcher.Status.*;
import static com.firesahc.xposed.godmodepro.runtime.matching.ReferenceMatcher.evaluate;
import static org.junit.Assert.assertEquals;

public class ReferenceMatcherTest {
    private static final String ID = "00000000-0000-4000-8000-000000000001";
    private static final String PKG = "example.app";
    private static final String HOST = PKG + "/.Main";
    private static final WindowSelector PAGE = new WindowSelector(Kind.ACTIVITY, HOST, null, null, null, null);
    private static final Node ROOT = new Node(-1, -1, "Root", "", "广告", "", null, false);
    private static final ElementSelector AD = new ElementSelector(null, null, exact("广告"), null, null, null);
    private static final ElementSelector FEED = new ElementSelector(null, PKG + ":id/feed", null, null, null, null);

    private static TextCondition exact(String value) {
        return new TextCondition(Mode.EXACT, value);
    }

    private static Node label(int parent, int position, String text) {
        return new Node(parent, position, "Label", "", text, "", null, false);
    }

    private static WindowSnapshot panel(Kind kind, String title, boolean complete) {
        return new WindowSnapshot(PKG, kind, HOST, "Panel", title, "v2",
                List.of(ROOT, label(0, 0, "检查更新"), label(0, 1, "广告")), complete);
    }

    private static WindowSnapshot page(Node... nodes) {
        return new WindowSnapshot(PKG, Kind.ACTIVITY, HOST, "", "", "", List.of(nodes), true);
    }

    private static ElementRule hide(ElementSelector selector, Cardinality count) {
        return new ElementRule(ID, PKG, PAGE, null, selector, count, ELEMENT);
    }

    @Test public void sameLayoutDoesNotOverrideDialogIdentityOrTitle() {
        WindowRule close = new WindowRule(ID, PKG,
                new WindowSelector(Kind.DIALOG, HOST, "Panel", exact("版本更新"), exact("v2"), null));
        assertEquals(new Result(MATCHED, List.of()), evaluate(close, panel(Kind.DIALOG, "版本更新", true)));
        assertEquals(NOT_MATCHED, evaluate(close, panel(Kind.DIALOG, "删除确认", true)).window());
        assertEquals(NOT_MATCHED, evaluate(close, panel(Kind.POPUP, "版本更新", true)).window());
        assertEquals(UNAVAILABLE, evaluate(close, panel(null, "版本更新", true)).window());
        assertEquals(INCOMPLETE, evaluate(close, panel(Kind.DIALOG, "版本更新", false)).window());
    }

    @Test public void menuEvidenceCanDifferFromHiddenTargetAndLoadingBlocksDismissalOnly() {
        ElementSelector marker = new ElementSelector(null, null, exact("检查更新"), null, null, null);
        WindowSelector popup = new WindowSelector(Kind.POPUP, HOST, "Panel", null, null, marker);
        WindowRule close = new WindowRule(ID, PKG, popup);
        assertEquals(MATCHED, evaluate(close, panel(Kind.POPUP, "", true)).window());
        assertEquals(INCOMPLETE, evaluate(close, panel(Kind.POPUP, null, true)).window());
        WindowSnapshot loading = panel(Kind.POPUP, "加载中…", true);
        assertEquals(NOT_MATCHED, evaluate(close, loading).window());
        ElementRule hide = new ElementRule(ID, PKG, popup, null, AD, UNIQUE, ELEMENT);
        assertEquals(List.of(2), evaluate(hide, loading).groups().get(0).targets());
        WindowSnapshot other = new WindowSnapshot(PKG, Kind.POPUP, HOST, "Panel", "", "",
                List.of(ROOT, label(0, 0, "广告")), true);
        assertEquals(new Result(NOT_MATCHED, List.of()), evaluate(hide, other));
    }

    @Test public void uniquenessRequiresCompleteScopeAndDoesNotCountWindowRoot() {
        WindowSnapshot duplicates = page(ROOT, label(0, 1, "广告"), label(0, 3, " 广告 "));
        assertEquals(List.of(new Group(0, AMBIGUOUS, 2, List.of())),
                evaluate(hide(AD, UNIQUE), duplicates).groups());
        assertEquals(List.of(1, 2), evaluate(hide(AD, ALL), duplicates).groups().get(0).targets());
        WindowSnapshot unreadable = page(ROOT, label(0, 1, "广告"), label(0, 3, null));
        WindowSnapshot truncated = new WindowSnapshot(PKG, Kind.ACTIVITY, HOST, "", "", "",
                List.of(ROOT, label(0, 1, "广告")), false);
        for (Cardinality count : Cardinality.values()) {
            assertEquals(new Result(INCOMPLETE, List.of()), evaluate(hide(AD, count), truncated));
            assertEquals(List.of(new Group(0, INCOMPLETE, 1, List.of())),
                    evaluate(hide(AD, count), unreadable).groups());
        }
    }

    @Test public void originalIndicesAndIndependentTextConditionsAreMandatory() {
        WindowSnapshot snapshot = page(ROOT, label(0, 0, null),
                new Node(0, 3, "Box", "", "", "", null, false),
                new Node(2, 1, "Label", "", "消息 4", "打开消息", null, false));
        ElementSelector path = new ElementSelector(null, null, null, null, List.of(3), null);
        assertEquals(List.of(2), evaluate(hide(path, UNIQUE), snapshot).groups().get(0).targets());
        ElementSelector missing = new ElementSelector(null, null, null, null, List.of(1), null);
        assertEquals(NOT_MATCHED, evaluate(hide(missing, UNIQUE), snapshot).groups().get(0).status());
        ElementSelector combined = new ElementSelector("Label", null,
                new TextCondition(Mode.PREFIX, "消息"), new TextCondition(Mode.SUFFIX, "消息"), null, "Box");
        assertEquals(List.of(3), evaluate(hide(combined, UNIQUE), snapshot).groups().get(0).targets());
        ElementSelector swapped = new ElementSelector("Label", null, exact("打开消息"), null, null, "Box");
        assertEquals(NOT_MATCHED, evaluate(hide(swapped, UNIQUE), snapshot).groups().get(0).status());
    }

    private static Node feed(int parent, int position) {
        return new Node(parent, position, "RecyclerView", PKG + ":id/feed", "", "", null, false);
    }

    private static Node item(int parent, int position, Integer type) {
        return new Node(parent, position, "Card", "", "", "", type, true);
    }

    private static ElementRule items(ItemScope scope, Cardinality count, Target target) {
        return new ElementRule(ID, PKG, PAGE, scope, AD, count, target);
    }

    @Test public void countEvidencePerItemBeforeMappingToCard() {
        WindowSnapshot snapshot = page(ROOT, feed(0, 0),
                item(1, 0, 0), label(2, 0, "广告"),
                item(1, 1, 0), label(4, 0, "广告"),
                item(1, 2, 0), label(6, 0, "广告"), label(6, 1, "广告"));
        ItemScope scope = new ItemScope(FEED, "Card", 0);
        Group first = new Group(2, MATCHED, 1, List.of(2));
        Group second = new Group(4, MATCHED, 1, List.of(4));
        assertEquals(List.of(first, second, new Group(6, AMBIGUOUS, 2, List.of())),
                evaluate(items(scope, UNIQUE, ITEM_ROOT), snapshot).groups());
        assertEquals(List.of(first, second, new Group(6, MATCHED, 2, List.of(6))),
                evaluate(items(scope, ALL, ITEM_ROOT), snapshot).groups());
        assertEquals(List.of(7, 8), evaluate(items(scope, ALL, ELEMENT), snapshot).groups().get(2).targets());
    }

    @Test public void zeroIsARealTypeAndRelativePathsStartAtEachItem() {
        WindowSnapshot snapshot = page(ROOT, feed(0, 0),
                item(1, 0, 1), label(2, 3, "广告"),
                item(1, 1, null), label(4, 3, "广告"),
                item(1, 2, 0), label(6, 3, "普通"));
        ItemScope scope = new ItemScope(FEED, null, 0);
        assertEquals(List.of(new Group(2, NOT_MATCHED, 0, List.of()),
                        new Group(4, INCOMPLETE, 0, List.of()), new Group(6, NOT_MATCHED, 0, List.of())),
                evaluate(items(scope, UNIQUE, ITEM_ROOT), snapshot).groups());
        ElementSelector relative = new ElementSelector(null, null, null, null, List.of(3), null);
        ElementRule rule = new ElementRule(ID, PKG, PAGE, new ItemScope(FEED, null, null), relative, UNIQUE, ELEMENT);
        assertEquals(List.of(new Group(2, MATCHED, 1, List.of(3)), new Group(4, MATCHED, 1, List.of(5)),
                new Group(6, MATCHED, 1, List.of(7))), evaluate(rule, snapshot).groups());
    }

    @Test public void nestedItemsAreNeverEvidenceForOuterCards() {
        WindowSnapshot snapshot = page(ROOT, feed(0, 0), item(1, 0, 0),
                feed(2, 0), item(3, 0, 0), label(4, 0, "广告"));
        ItemScope ambiguous = new ItemScope(FEED, null, null);
        assertEquals(List.of(new Group(0, AMBIGUOUS, 2, List.of())),
                evaluate(items(ambiguous, ALL, ITEM_ROOT), snapshot).groups());
        ElementSelector outer = new ElementSelector(null, FEED.resource(), null, null, List.of(0), null);
        assertEquals(List.of(new Group(2, NOT_MATCHED, 0, List.of())),
                evaluate(items(new ItemScope(outer, null, null), ALL, ITEM_ROOT), snapshot).groups());
    }
}
