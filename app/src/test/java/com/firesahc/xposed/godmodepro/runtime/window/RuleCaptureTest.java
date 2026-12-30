package com.firesahc.xposed.godmodepro.runtime.window;

import com.firesahc.xposed.godmodepro.rule.ActiveRules;
import com.firesahc.xposed.godmodepro.rule.Rule;
import com.firesahc.xposed.godmodepro.rule.Rule.*;
import com.firesahc.xposed.godmodepro.rule.RuleCodec;
import com.firesahc.xposed.godmodepro.runtime.execution.RuleIndex;
import com.firesahc.xposed.godmodepro.runtime.matching.ReferenceMatcher;
import com.firesahc.xposed.godmodepro.runtime.observation.WindowSnapshot;
import com.firesahc.xposed.godmodepro.runtime.observation.WindowSnapshot.Node;
import org.junit.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.Assert.*;
import static com.firesahc.xposed.godmodepro.runtime.window.ElementSelectionOptions.Mode.*;

public class RuleCaptureTest {
    private static final String PKG = "example.app";
    private static WindowSnapshot panel(Kind kind, String title, String... labels) {
        List<Node> nodes = new ArrayList<>();
        nodes.add(new Node(-1, -1, "Root", "", "", "", null, false));
        for (String label : labels)
            nodes.add(new Node(0, nodes.size() - 1, "Button", PKG + ":id/update_action",
                    label, "", null, false));
        return new WindowSnapshot(PKG, kind, PKG + "/.Main", "Panel", title, "", nodes, true);
    }

    private static ElementRule remove(WindowSnapshot page, RuleCapture.Draft draft) {
        return new ElementRule("00000000-0000-4000-8000-000000000001", page.packageName(),
                draft.selector(), new Remove(false));
    }

    private static ElementRule exactLabel(WindowSnapshot snapshot) {
        var text = new TextCondition(Mode.EXACT, snapshot.nodes().get(1).text());
        var draft = RuleCapture.select(snapshot, 1, -1, ElementSelectionOptions.unique(null).condition(true, text));
        return remove(snapshot, draft);
    }

    @Test public void windowInfoDistinguishesAbsentPendingAndUnavailableTitles() {
        assertEquals(EditSession.TitleState.UNAVAILABLE, EditSession.WindowInfo.observe(null, -1).titleState());
        var incomplete = new WindowSnapshot(PKG, Kind.DIALOG, PKG + "/.Main", "Panel", "", "", List.of(), false);
        assertEquals(EditSession.TitleState.UNAVAILABLE, EditSession.WindowInfo.observe(incomplete, -1).titleState());
        for (Kind kind : new Kind[]{Kind.DIALOG, Kind.POPUP}) {
            for (String title : new String[]{null, "加载中…"}) {
                var pending = EditSession.WindowInfo.observe(panel(kind, title), -1);
                assertNull(pending.selector());
                assertEquals("Panel", pending.owner());
                assertEquals(EditSession.TitleState.PENDING, pending.titleState());
            }
            var empty = EditSession.WindowInfo.observe(panel(kind, ""), -1);
            assertNotNull(empty.selector());
            assertEquals(EditSession.TitleState.UNUSED, empty.titleState());
            var exact = EditSession.WindowInfo.observe(panel(kind, "Heading"), -1);
            assertEquals(EditSession.TitleState.EXACT, exact.titleState());
            assertEquals("Heading", exact.selector().title().value());
            assertEquals(exact, EditSession.WindowInfo.from(exact.selector()));
        }
        var page = EditSession.WindowInfo.observe(panel(Kind.ACTIVITY, "Heading"), -1);
        assertEquals(EditSession.TitleState.UNUSED, page.titleState());
        assertNull(page.owner());
    }

    @Test public void windowSummaryMatchesSavedConditionsWithoutRequiringDismissal() {
        for (Kind kind : Kind.values()) {
            var page = panel(kind, "", "section", "one", "two");
            var plain = RuleCapture.window(page, -1);
            assertNotNull(plain);
            assertNull(plain.title());
            assertNull(plain.contains());
            assertNull(RuleCapture.close(page, -1));
            var pinned = RuleCapture.window(page, 1);
            for (int target : new int[]{2, 3}) {
                var rule = remove(page, RuleCapture.select(page, target, 1, null));
                assertEquals(pinned, RuleCodec.decode(RuleCodec.encode(rule)).window());
                assertFalse(RuleCapture.matches(rule, panel(kind, "", "other", "one", "two"), target));
            }
            var titled = RuleCapture.window(panel(kind, "Heading"), -1);
            if (kind == Kind.ACTIVITY) {
                assertNull(titled.owner());
                assertNull(titled.title());
            } else {
                assertEquals("Panel", titled.owner());
                assertEquals("Heading", titled.title().value());
                assertNull(RuleCapture.window(panel(kind, null), -1));
                assertEquals(pinned, RuleCapture.close(page, 1).window());
            }
        }
    }

    @Test public void capturePreviewReloadAndUndoUseSameConditions() {
        for (Kind kind : Kind.values()) {
            var initial = panel(kind, "", "消息 1");
            var next = panel(kind, "", "消息 2");
            ElementRule draft = remove(initial, RuleCapture.select(initial, 1, -1, null));
            assertNull(draft.element().text());
            assertTrue(RuleCapture.matches(draft, next, 1));
            assertFalse(RuleCapture.matches(exactLabel(initial), next, 1));
            RuleIndex index = new RuleIndex(PKG, List.of(RuleCodec.encode(draft)));
            var plan = index.evaluate(next, draft);
            assertEquals(List.of(1), plan.previewTargets());
            assertEquals(plan.previewTargets(), plan.targets().get(draft.id()));
            for (Kind other : Kind.values()) if (other != kind)
                assertTrue(index.evaluate(panel(other, "", "消息 1"), null).targets().isEmpty());
            assertTrue(new RuleIndex(PKG, List.of()).evaluate(next, null).targets().isEmpty());
        }
    }

    @Test public void locationIsIndependentOfOperationAndChecksWindowEvidence() {
        var page = panel(Kind.ACTIVITY, "", "VIP", "A", "B");
        var patch = new Modify(null, null, 0.4f, null, "Custom", null);
        var initial = RuleCapture.select(page, 2, -1, null);
        assertEquals("A", initial.selector().element().text().value());
        var updated = RuleCapture.select(page, 2, 1, ElementSelectionOptions.unique(null).structure(true));
        assertEquals(List.of(2), updated.targets());
        var modified = remove(page, updated).withOperation(patch);
        var located = ReferenceMatcher.locate(PKG, updated.selector(), page);
        assertEquals(located, ReferenceMatcher.evaluate(modified, page).summary());
        assertEquals(located, ReferenceMatcher.evaluate(remove(page, updated), page).summary());
        assertTrue(ReferenceMatcher.locate("other.app", updated.selector(), page).targets().isEmpty());
        var partial = new WindowSnapshot(PKG, page.kind(), page.host(), page.owner(), page.title(),
                page.detail(), page.nodes(), false);
        assertTrue(ReferenceMatcher.locate(PKG, updated.selector(), partial).incomplete());
        assertEquals("VIP", modified.window().contains().text().value());
        assertEquals(modified, ActiveRules.decode(RuleCodec.encode(modified)));
        var changed = panel(Kind.ACTIVITY, "", "Other", "A", "B");
        assertFalse(RuleCapture.matches(modified, changed, 2));
        assertTrue(RuleCapture.targets(updated.selector(), changed).isEmpty());
    }

    @Test public void losingListObservationKeepsUniqueSelectionCounts() {
        var list = new ElementSelector("List", PKG + ":id/feed", null, null, null, null);
        var selected = new EditSession.Selection(1, "AVAILABLE", new ItemScope(list, "Card", 0), 1, 0, 0, 0, 0);
        assertTrue(selected.feedAvailable());
        var disabled = selected.withoutItems();
        assertFalse(disabled.feedAvailable());
        assertEquals("UNSUPPORTED", disabled.availability());
        assertEquals(selected.count(), disabled.count());
        assertEquals(selected.targetCount(), disabled.targetCount());
    }

    @Test public void emptySessionNeverManufacturesAnOperationOrRule() {
        EditSession session = new EditSession(null);
        session.clearSelection();
        assertNull(session.operation());
        assertNull(session.draft());
        assertNull(session.capture());
        assertFalse(session.located());
        assertNull(session.bookmark());
        assertThrows(IllegalArgumentException.class, () -> session.configure(new Remove(false)));
    }

    @Test public void editingRequiresPreviewForModifyAndBothFeedTargets() {
        var single = ElementSelectionOptions.unique(null);
        var node = panel(Kind.ACTIVITY, "", "Ad").nodes().get(1);
        var card = single.switchTo(FEED_ROOT, node, null);
        var item = single.switchTo(FEED_ELEMENT, node, null);
        var modify = new Modify(null, null, null, null, "", null);
        assertFalse(EditSession.needsPreview(card, null));
        assertFalse(EditSession.needsPreview(item, null));
        assertTrue(EditSession.needsPreview(single, modify));
        for (Remove remove : List.of(new Remove(false), new Remove(true))) {
            assertFalse(EditSession.needsPreview(single, remove));
            assertTrue(EditSession.needsPreview(card, remove));
            assertTrue(EditSession.needsPreview(item, remove));
        }
    }

    @Test public void duplicateOrDifferentInstanceCannotConfirmDraft() {
        var first = panel(Kind.ACTIVITY, "", "A", "B");
        assertNull(RuleCapture.select(first, 1, -1, ElementSelectionOptions.unique(null)).selector());
        Rule draft = exactLabel(first);
        assertTrue(RuleCapture.matches(draft, first, 1));
        assertFalse(RuleCapture.matches(draft, panel(Kind.ACTIVITY, "", "B", "A"), 1));
        assertFalse(RuleCapture.matches(draft, panel(Kind.ACTIVITY, "", "A", "A"), 1));
    }

    @Test public void loadingAndUnknownTitleCannotCloseAndDifferentTitleFailsRecheck() {
        assertTrue(RuleCapture.heading("android:id/alertTitle"));
        assertTrue(RuleCapture.heading(PKG + ":id/sample_title"));
        assertFalse(RuleCapture.heading(PKG + ":id/subtitle"));
        assertNull(RuleCapture.close(panel(Kind.DIALOG, "正在载入…"), -1));
        assertNull(RuleCapture.close(panel(Kind.DIALOG, null), -1));
        Rule draft = RuleCapture.close(panel(Kind.DIALOG, "发现新版本"), -1);
        RuleIndex index = new RuleIndex(PKG, List.of(RuleCodec.encode(draft)));
        assertTrue(index.evaluate(panel(Kind.DIALOG, "发现新版本"), null).closeMatched());
        assertFalse(index.evaluate(panel(Kind.DIALOG, "确认删除"), null).closeMatched());
        assertFalse(index.evaluate(panel(Kind.DIALOG, "正在载入…"), null).closeMatched());
    }

    @Test public void untitledPopupRequiresExplicitMarkerForDismissal() {
        var menu = panel(Kind.POPUP, "", "检查更新");
        assertNull(RuleCapture.close(menu, -1));
        Rule draft = RuleCapture.close(menu, 1);
        assertTrue(draft.closesWindow());
        assertTrue(RuleCapture.matches(draft, menu, -1));
        assertFalse(RuleCapture.matches(draft, panel(Kind.POPUP, "", "其他"), -1));
    }

    @Test public void genericHeadingNeedsAdditionalEvidenceAndCannotLoseItOnSave() {
        var initial = panel(Kind.DIALOG, "提示", "检查更新");
        assertThrows(IllegalArgumentException.class, () -> RuleCapture.close(initial, -1));
        Rule draft = RuleCapture.close(initial, 1);
        assertTrue(draft.label().contains("检查更新"));
        assertFalse(RuleCapture.matches(draft, panel(Kind.DIALOG, "提示", "删除"), -1));
        assertFalse(RuleCapture.matches(draft, panel(Kind.DIALOG, "提示"), -1));
    }

    @Test public void futurePoliciesCannotBeActivatedByEncodedRows() {
        ElementRule draft = exactLabel(panel(Kind.ACTIVITY, "", "A"));
        String all = RuleCodec.encode(new ElementRule(draft.id(), PKG, draft.window(),
                new ItemScope(draft.element(), null, null),
                draft.element(), Target.ELEMENT));
        assertThrows(IllegalArgumentException.class, () -> ActiveRules.decode(all));
        assertThrows(IllegalArgumentException.class, () -> new RuleIndex(PKG, List.of(all)));
    }

    @Test public void markerAndElementAreIndependentAndAmbiguityIsExplicit() {
        var initial = panel(Kind.ACTIVITY, "", "VIP", "A", "A");
        var ambiguous = RuleCapture.select(initial, 2, 1, null);
        assertNull(ambiguous.selector());
        assertEquals(3, ambiguous.count());
        var exact = ElementSelectionOptions.unique(null).condition(true, new TextCondition(Mode.EXACT, "A"));
        var duplicate = RuleCapture.select(initial, 2, 1, exact);
        assertEquals(2, duplicate.count());
        assertNull(duplicate.selector());
        assertTrue(duplicate.targets().isEmpty());
        var single = RuleCapture.select(initial, 2, 1, exact.structure(true));
        var saved = remove(initial, single);
        var plan = new RuleIndex(PKG, List.of(RuleCodec.encode(saved))).evaluate(initial, saved);
        assertEquals(List.of(2), plan.previewTargets());
        assertEquals(plan.previewTargets(), plan.targets().get(saved.id()));
        assertTrue(RuleCapture.targets(saved, panel(Kind.ACTIVITY, "", "B", "A", "A")).isEmpty());
        assertFalse(RuleCapture.sameMarker(initial, 2, saved.window().contains()));
        assertNull(RuleCapture.select(initial, 1, -1, exact).selector());
    }

    @Test public void structuralSelectionUsesActualChildPositionsAndNeverFallsBack() {
        Node root = new Node(-1, -1, "Root", "", "", "", null, false);
        Node parent = new Node(0, 3, "Row", "", "", "", null, false);
        Node icon = new Node(1, 5, "Icon", "", "", "", null, false);
        var initial = new WindowSnapshot(PKG, Kind.ACTIVITY, PKG + "/.Main", null, "", "",
                List.of(root, parent, icon), true);
        assertNull(RuleCapture.select(initial, 2, -1, null).selector());
        var draft = RuleCapture.select(initial, 2, -1, ElementSelectionOptions.unique(null).structure(true).structure(false));
        assertEquals(List.of(3, 5), draft.selector().element().path());
        assertEquals("Row", draft.selector().element().parentClass());
        var shifted = new WindowSnapshot(PKG, Kind.ACTIVITY, PKG + "/.Main", null, "", "",
                List.of(root, parent, new Node(1, 4, "Icon", "", "", "", null, false)), true);
        assertFalse(RuleCapture.matches(remove(initial, draft), shifted, 2));
    }

    private static boolean[] checkFeedHints(WindowSnapshot page) {
        boolean[] hints = RuleCapture.feedHints(page);
        for (int i = 1; i < hints.length; i++) {
            var feed = RuleCapture.feed(page, i, RuleCapture.itemRoot(page, i));
            assertEquals("node " + i, "AVAILABLE".equals(feed.availability()), hints[i]);
        }
        return hints;
    }

    @Test public void feedHintsFollowCardBoundariesAndIgnoreWindowAmbiguity() {
        var nodes = List.of(new Node(-1, -1, "Root", "", "", "", null, false),
                new Node(0, 0, "List", PKG + ":id/feed", "", "", null, false),
                new Node(1, 0, "Card", "", "", "", 0, true),
                new Node(2, 0, "Box", "", "", "", null, false),
                new Node(3, 0, "Label", PKG + ":id/tag", "Ad", "", null, false),
                new Node(1, 1, "Card", "", "", "", null, true),
                new Node(5, 0, "Label", PKG + ":id/tag", "Ad", "", null, false),
                new Node(1, 2, "Card", "", "", "", 1, true),
                new Node(7, 0, "Label", PKG + ":id/tag", "Ad", "", null, false),
                new Node(0, 1, "Button", "", "", "", null, false));
        var page = new WindowSnapshot(PKG, Kind.ACTIVITY, PKG + "/.Main", null, "", "", nodes, true);
        assertNull(RuleCapture.select(page, 4, -1, null).selector());
        assertArrayEquals(new boolean[]{false, false, false, true, true, false, false, false, true, false},
                checkFeedHints(page));
        var incomplete = new WindowSnapshot(PKG, Kind.ACTIVITY, page.host(), null, "", "", nodes, false);
        assertArrayEquals(new boolean[nodes.size()], checkFeedHints(incomplete));
    }

    @Test public void unrepresentableListPathDoesNotDisableOtherLists() {
        var nodes = List.of(new Node(-1, -1, "Root", "", "", "", null, false),
                new Node(0, 65536, "List", "", "", "", null, false),
                new Node(1, 0, "Card", "", "", "", 0, true),
                new Node(2, 0, "Label", "", "Ad", "", null, false),
                new Node(0, 1, "List", "", "", "", null, false),
                new Node(4, 0, "Card", "", "", "", 0, true),
                new Node(5, 0, "Label", "", "Ad", "", null, false));
        var page = new WindowSnapshot(PKG, Kind.ACTIVITY, PKG + "/.Main", null, "", "", nodes, true);
        assertArrayEquals(new boolean[]{false, false, false, false, false, false, true}, checkFeedHints(page));
    }

    @Test public void nestedListCannotBePinnedByAnOuterCardPosition() {
        for (String resource : List.of("", PKG + ":id/outer", PKG + ":id/inner")) {
            var nodes = List.of(new Node(-1, -1, "Root", "", "", "", null, false),
                    new Node(0, 0, "List", PKG + ":id/outer", "", "", null, false),
                    new Node(1, 0, "Card", "", "", "", 0, true),
                    new Node(2, 0, "Box", "", "", "", null, false),
                    new Node(3, 0, "List", resource, "", "", null, false),
                    new Node(4, 0, "Card", "", "", "", 0, true),
                    new Node(5, 0, "Label", "", "Ad", "", null, false));
            var page = new WindowSnapshot(PKG, Kind.ACTIVITY, PKG + "/.Main", null, "", "", nodes, true);
            assertEquals("CONTAINER_AMBIGUOUS", RuleCapture.feed(page, 6, 5).availability());
            assertEquals("CONTAINER_AMBIGUOUS", RuleCapture.feed(page, 4, 2).availability());
            assertArrayEquals(new boolean[]{false, false, false, true, false, false, false}, checkFeedHints(page));
            var options = ElementSelectionOptions.unique(null).switchTo(FEED_ELEMENT, nodes.get(6), null);
            assertNull(RuleCapture.select(page, 6, -1, options).selector());
            assertNotNull(RuleCapture.select(page, 6, -1, null).selector());
        }
    }

    @Test public void itemDraftKeepsRelativePathAndZeroTypeAcrossReload() {
        String pkg = "com.firesahc.xposed.godmodepro.testtarget";
        var nodes = List.of(new Node(-1, -1, "Root", "", "", "", null, false),
                new Node(0, 3, "List", pkg + ":id/feed", "", "", null, false),
                new Node(1, 0, "Card", "", "", "", 0, true),
                new Node(2, 5, "Label", "", "Ad", "paid", null, false),
                new Node(1, 1, "Card", "", "", "", 1, true),
                new Node(4, 5, "Label", "", "Ad", "paid", null, false),
                new Node(1, 2, "Card", "", "", "", 0, true),
                new Node(6, 5, "Label", "", "Article", "news", null, false));
        var page = new WindowSnapshot(pkg, Kind.ACTIVITY, pkg + "/.Main", null, "", "", nodes, true);
        var ad = new TextCondition(Mode.PREFIX, "Ad");
        var paid = new TextCondition(Mode.EXACT, "paid");
        var options = new ElementSelectionOptions(ad, paid, true, true, FEED_ROOT, true, true);
        var result = RuleCapture.select(page, 3, -1, options);
        assertEquals(List.of(2), result.targets());
        assertEquals(List.of(5), result.selector().element().path());
        assertEquals(Integer.valueOf(0), result.selector().item().viewType());
        var saved = remove(page, result);
        assertEquals(saved, ActiveRules.decode(RuleCodec.encode(saved)));
        assertTrue(ReferenceMatcher.locate(PKG, result.selector(), page).targets().isEmpty());
        assertNull(RuleCapture.select(page, 7, -1, options).selector());
        assertNull(RuleCapture.select(page, 1, -1, options).selector());
        assertEquals("ROOT_SELECTED", RuleCapture.feed(page, 2, 2).availability());

        var automatic = ElementSelectionOptions.unique(ad);
        var sample = nodes.get(3);
        var corresponding = automatic.switchTo(FEED_ELEMENT, sample, null);
        assertNull(corresponding.text());
        assertTrue(corresponding.path());
        assertEquals(List.of(3, 7), RuleCapture.select(page, 3, -1, corresponding).targets());
        var card = corresponding.switchTo(FEED_ROOT, sample, null);
        assertEquals("Ad", card.text().value());
        assertEquals(List.of(2), RuleCapture.select(page, 3, -1, card).targets());
        assertNull(card.condition(true, null).switchTo(UNIQUE, sample, ad).text());
        assertEquals(ad, automatic.condition(true, ad).switchTo(FEED_ELEMENT, sample, null).text());

        var duplicate = new ArrayList<>(nodes);
        duplicate.add(new Node(0, 6, "List", pkg + ":id/feed", "", "", null, false));
        var two = new WindowSnapshot(pkg, Kind.ACTIVITY, page.host(), null, "", "", duplicate, true);
        assertTrue(checkFeedHints(two)[3]);
        var scoped = RuleCapture.select(two, 3, -1, corresponding);
        assertEquals(List.of(3), scoped.selector().item().container().path());
        assertEquals(List.of(3, 7), scoped.targets());
        assertTrue(RuleCapture.targets(saved, two).isEmpty());
        duplicate.set(2, new Node(1, 0, "Card", "", "", "", null, true));
        var unknown = new WindowSnapshot(pkg, Kind.ACTIVITY, page.host(), null, "", "", duplicate, true);
        assertEquals("BINDING_UNKNOWN", RuleCapture.feed(unknown, 3, 2).availability());
        assertNull(RuleCapture.select(unknown, 3, -1, corresponding).selector());
    }
}
