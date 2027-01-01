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

    private static ElementConditions marker(WindowSnapshot page, int index) {
        return new ElementConditions(RuleCapture.condition(page, index, 0,
                RuleCapture.evidenceOptions(page.nodes().get(index), false)), null);
    }

    private static RuleCapture.Draft select(WindowSnapshot page, int selected, int evidence, ElementSelectionOptions options) {
        var feed = options != null && options.item()
                ? RuleCapture.feed(page, selected, RuleCapture.itemRoot(page, selected)) : null;
        return RuleCapture.select(page, selected, evidence > 0 ? marker(page, evidence) : null, options, feed, null);
    }

    private static ElementRule remove(WindowSnapshot page, RuleCapture.Draft draft) {
        return new ElementRule("00000000-0000-4000-8000-000000000001", page.packageName(),
                draft.selector(), new Remove(false));
    }

    private static ElementRule exactLabel(WindowSnapshot snapshot) {
        var text = new TextCondition(Mode.EXACT, snapshot.nodes().get(1).text());
        var draft = select(snapshot, 1, -1, ElementSelectionOptions.unique(null).condition(true, text));
        return remove(snapshot, draft);
    }

    private static WindowSnapshot cards(String label, String second) {
        return new WindowSnapshot(PKG, Kind.ACTIVITY, PKG + "/.Main", null, "", "", List.of(
                new Node(-1, -1, "Root", "", "", "", null, false),
                new Node(0, 0, "Title", "", "Offers today", "section", null, false),
                new Node(0, 1, "Panel", "", "", "", null, false),
                new Node(2, 0, "Box", "", "", "", null, false),
                new Node(3, 0, "Badge", "", label, "badge", null, false),
                new Node(3, 1, "Badge", "", label, "badge", null, false),
                new Node(0, 2, "Panel", "", "", "", null, false),
                new Node(6, 0, "Badge", "", second, "", null, false)), true);
    }

    @Test public void anonymousWindowMarkerRequiresItsOwnDescendant() {
        var page = cards("Sponsored", "Ordinary");
        var empty = ElementSelectionOptions.unique(null);
        assertNull(RuleCapture.condition(page, 2, 0, empty));
        var parent = RuleCapture.condition(page, 2, 0, empty, true);
        var child = RuleCapture.condition(page, 4, 2, RuleCapture.evidenceOptions(page.nodes().get(4), true).structure(true));
        var marker = new ElementConditions(parent, child);
        var draft = RuleCapture.select(page, 1, marker, null, null, null);
        assertNotNull(draft.selector());
        assertEquals(marker, draft.selector().window().contains());
        assertTrue(RuleCapture.targets(draft.selector(), cards("Other", "Sponsored")).isEmpty());
    }

    @Test public void configuredEvidenceSurvivesCaptureAndNarrowsAnonymousTarget() {
        var page = cards("Sponsored offer", "Ordinary");
        var windowOptions = RuleCapture.evidenceOptions(page.nodes().get(1), false);
        assertEquals("section", windowOptions.description().value());
        var window = RuleCapture.condition(page, 1, 0, windowOptions
                .condition(true, new TextCondition(Mode.PREFIX, "Offers")).condition(false, null).structure(true));
        assertEquals(List.of(0), window.path());
        assertNull(window.description());
        var options = RuleCapture.evidenceOptions(page.nodes().get(4), true);
        assertNull(options.description());
        var condition = options.condition(true, new TextCondition(Mode.CONTAINS, "Sponsored")).structure(false);
        assertNull(RuleCapture.condition(page, 7, 2, condition));
        assertNull(RuleCapture.condition(page, 7, 6, condition));
        var child = RuleCapture.condition(page, 4, 2, condition);
        assertEquals("Box", child.parentClass());
        assertEquals(List.of(0, 0), RuleCapture.condition(page, 4, 2, condition.structure(true)).path());
        var draft = RuleCapture.select(page, 2, new ElementConditions(window, null), null, null, child);
        assertEquals(List.of(2), draft.targets());
        var rule = (ElementRule) ActiveRules.decode(RuleCodec.encode(remove(page, draft)));
        assertEquals(window, rule.window().contains().self());
        assertEquals(child, rule.conditions().descendant());
        assertTrue(RuleCapture.matches(rule, cards("Sponsored post", "Other"), 2));
        assertFalse(RuleCapture.matches(rule, cards("Organic", "Sponsored"), 2));
        assertNull(RuleCapture.select(page, 2, new ElementConditions(window, null), null, null, null).selector());
        assertNull(RuleCapture.select(page, 2, new ElementConditions(window, null), ElementSelectionOptions.unique(null)
                .switchTo(FEED_ROOT, null), null, child).selector());
    }

    @Test public void evidenceDefaultsAndMinimumConditionsDependOnScope() {
        var page = cards("", "test");
        var options = RuleCapture.evidenceOptions(page.nodes().get(4), true);
        assertEquals("badge", options.description().value());
        var empty = ElementSelectionOptions.unique(null);
        assertNull(RuleCapture.condition(page, 3, 2, empty));
        assertNotNull(RuleCapture.condition(page, 3, 2, empty.structure(false)));
        assertNull(RuleCapture.condition(page, 3, 0, empty.structure(false)));
        assertNotNull(RuleCapture.condition(page, 3, 0, empty.structure(true)));
        assertNull(RuleCapture.condition(page, 2, 2, empty.structure(true)));
        assertNull(RuleCapture.condition(cards(null, "test"), 4, 0, options));
        assertNull(RuleCapture.condition(page, 3, -1, empty.structure(true)));
    }

    @Test public void windowInfoDistinguishesAbsentPendingAndUnavailableTitles() {
        assertEquals(EditSession.TitleState.UNAVAILABLE, EditSession.WindowInfo.observe(null, null).titleState());
        var incomplete = new WindowSnapshot(PKG, Kind.DIALOG, PKG + "/.Main", "Panel", "", "", List.of(), false);
        assertEquals(EditSession.TitleState.UNAVAILABLE, EditSession.WindowInfo.observe(incomplete, null).titleState());
        for (Kind kind : new Kind[]{Kind.DIALOG, Kind.POPUP}) {
            for (String title : new String[]{null, "加载中…"}) {
                var pending = EditSession.WindowInfo.observe(panel(kind, title), null);
                assertNull(pending.selector());
                assertEquals("Panel", pending.owner());
                assertEquals(EditSession.TitleState.PENDING, pending.titleState());
            }
            var empty = EditSession.WindowInfo.observe(panel(kind, ""), null);
            assertNotNull(empty.selector());
            assertEquals(EditSession.TitleState.UNUSED, empty.titleState());
            var exact = EditSession.WindowInfo.observe(panel(kind, "Heading"), null);
            assertEquals(EditSession.TitleState.EXACT, exact.titleState());
            assertEquals("Heading", exact.selector().title().value());
            assertEquals(exact, EditSession.WindowInfo.from(exact.selector()));
        }
        var page = EditSession.WindowInfo.observe(panel(Kind.ACTIVITY, "Heading"), null);
        assertEquals(EditSession.TitleState.UNUSED, page.titleState());
        assertNull(page.owner());
    }

    @Test public void windowSummaryMatchesSavedConditionsWithoutRequiringDismissal() {
        for (Kind kind : Kind.values()) {
            var page = panel(kind, "", "section", "one", "two");
            var plain = RuleCapture.window(page, null);
            assertNotNull(plain);
            assertNull(plain.title());
            assertNull(plain.contains());
            assertNull(RuleCapture.close(page, null));
            var pinned = RuleCapture.window(page, marker(page, 1));
            for (int target : new int[]{2, 3}) {
                var rule = remove(page, select(page, target, 1, null));
                assertEquals(pinned, RuleCodec.decode(RuleCodec.encode(rule)).window());
                assertFalse(RuleCapture.matches(rule, panel(kind, "", "other", "one", "two"), target));
            }
            var titled = RuleCapture.window(panel(kind, "Heading"), null);
            if (kind == Kind.ACTIVITY) {
                assertNull(titled.owner());
                assertNull(titled.title());
            } else {
                assertEquals("Panel", titled.owner());
                assertEquals("Heading", titled.title().value());
                assertNull(RuleCapture.window(panel(kind, null), null));
                assertEquals(pinned, RuleCapture.close(page, marker(page, 1)).window());
            }
        }
    }

    @Test public void capturePreviewReloadAndUndoUseSameConditions() {
        for (Kind kind : Kind.values()) {
            var initial = panel(kind, "", "消息 1");
            var next = panel(kind, "", "消息 2");
            ElementRule draft = remove(initial, select(initial, 1, -1, null));
            assertNull(draft.conditions().self().text());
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
        var initial = select(page, 2, -1, null);
        assertEquals("A", initial.selector().conditions().self().text().value());
        var updated = select(page, 2, 1, ElementSelectionOptions.unique(null).structure(true));
        assertEquals(List.of(2), updated.targets());
        var modified = remove(page, updated).withOperation(patch);
        var located = ReferenceMatcher.locate(PKG, updated.selector(), page);
        assertEquals(located, ReferenceMatcher.evaluate(modified, page).summary());
        assertEquals(located, ReferenceMatcher.evaluate(remove(page, updated), page).summary());
        assertTrue(ReferenceMatcher.locate("other.app", updated.selector(), page).targets().isEmpty());
        var partial = new WindowSnapshot(PKG, page.kind(), page.host(), page.owner(), page.title(),
                page.detail(), page.nodes(), false);
        assertTrue(ReferenceMatcher.locate(PKG, updated.selector(), partial).incomplete());
        assertEquals("VIP", modified.window().contains().self().text().value());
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
        var card = single.switchTo(FEED_ROOT, null);
        var item = single.switchTo(FEED_ELEMENT, null);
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
        assertNull(select(first, 1, -1, ElementSelectionOptions.unique(null)).selector());
        Rule draft = exactLabel(first);
        assertTrue(RuleCapture.matches(draft, first, 1));
        assertFalse(RuleCapture.matches(draft, panel(Kind.ACTIVITY, "", "B", "A"), 1));
        assertFalse(RuleCapture.matches(draft, panel(Kind.ACTIVITY, "", "A", "A"), 1));
    }

    @Test public void loadingAndUnknownTitleCannotCloseAndDifferentTitleFailsRecheck() {
        assertTrue(RuleCapture.heading("android:id/alertTitle"));
        assertTrue(RuleCapture.heading(PKG + ":id/sample_title"));
        assertFalse(RuleCapture.heading(PKG + ":id/subtitle"));
        assertNull(RuleCapture.close(panel(Kind.DIALOG, "正在载入…"), null));
        assertNull(RuleCapture.close(panel(Kind.DIALOG, null), null));
        Rule draft = RuleCapture.close(panel(Kind.DIALOG, "发现新版本"), null);
        RuleIndex index = new RuleIndex(PKG, List.of(RuleCodec.encode(draft)));
        assertTrue(index.evaluate(panel(Kind.DIALOG, "发现新版本"), null).closeMatched());
        assertFalse(index.evaluate(panel(Kind.DIALOG, "确认删除"), null).closeMatched());
        assertFalse(index.evaluate(panel(Kind.DIALOG, "正在载入…"), null).closeMatched());
    }

    @Test public void untitledPopupRequiresExplicitMarkerForDismissal() {
        var menu = panel(Kind.POPUP, "", "检查更新");
        assertNull(RuleCapture.close(menu, null));
        Rule draft = RuleCapture.close(menu, marker(menu, 1));
        assertTrue(draft.closesWindow());
        assertTrue(RuleCapture.matches(draft, menu, -1));
        assertFalse(RuleCapture.matches(draft, panel(Kind.POPUP, "", "其他"), -1));
    }

    @Test public void genericHeadingNeedsAdditionalEvidenceAndCannotLoseItOnSave() {
        var initial = panel(Kind.DIALOG, "提示", "检查更新");
        assertThrows(IllegalArgumentException.class, () -> RuleCapture.close(initial, null));
        Rule draft = RuleCapture.close(initial, marker(initial, 1));
        assertTrue(draft.label().contains("检查更新"));
        assertFalse(RuleCapture.matches(draft, panel(Kind.DIALOG, "提示", "删除"), -1));
        assertFalse(RuleCapture.matches(draft, panel(Kind.DIALOG, "提示"), -1));
    }

    @Test public void futurePoliciesCannotBeActivatedByEncodedRows() {
        ElementRule draft = exactLabel(panel(Kind.ACTIVITY, "", "A"));
        String all = RuleCodec.encode(new ElementRule(draft.id(), PKG, draft.window(),
                new ItemScope(draft.conditions().self(), null, null),
                draft.conditions().self(), Target.ELEMENT));
        assertThrows(IllegalArgumentException.class, () -> ActiveRules.decode(all));
        assertThrows(IllegalArgumentException.class, () -> new RuleIndex(PKG, List.of(all)));
    }

    @Test public void markerAndElementAreIndependentAndAmbiguityIsExplicit() {
        var initial = panel(Kind.ACTIVITY, "", "VIP", "A", "A");
        var ambiguous = select(initial, 2, 1, null);
        assertNull(ambiguous.selector());
        assertEquals(3, ambiguous.count());
        var exact = ElementSelectionOptions.unique(null).condition(true, new TextCondition(Mode.EXACT, "A"));
        var duplicate = select(initial, 2, 1, exact);
        assertEquals(2, duplicate.count());
        assertNull(duplicate.selector());
        assertTrue(duplicate.targets().isEmpty());
        var single = select(initial, 2, 1, exact.structure(true));
        var saved = remove(initial, single);
        var plan = new RuleIndex(PKG, List.of(RuleCodec.encode(saved))).evaluate(initial, saved);
        assertEquals(List.of(2), plan.previewTargets());
        assertEquals(plan.previewTargets(), plan.targets().get(saved.id()));
        assertTrue(RuleCapture.targets(saved, panel(Kind.ACTIVITY, "", "B", "A", "A")).isEmpty());
        assertFalse(ReferenceMatcher.matchesEvidence(initial, 2, 0, saved.window().contains().self()));
        assertNull(select(initial, 1, -1, exact).selector());
    }

    @Test public void structuralSelectionUsesActualChildPositionsAndNeverFallsBack() {
        Node root = new Node(-1, -1, "Root", "", "", "", null, false);
        Node parent = new Node(0, 3, "Row", "", "", "", null, false);
        Node icon = new Node(1, 5, "Icon", "", "", "", null, false);
        var initial = new WindowSnapshot(PKG, Kind.ACTIVITY, PKG + "/.Main", null, "", "",
                List.of(root, parent, icon), true);
        assertNull(select(initial, 2, -1, null).selector());
        var draft = select(initial, 2, -1, ElementSelectionOptions.unique(null).structure(true).structure(false));
        assertEquals(List.of(3, 5), draft.selector().conditions().self().path());
        assertEquals("Row", draft.selector().conditions().self().parentClass());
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
        assertNull(select(page, 4, -1, null).selector());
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
            var options = ElementSelectionOptions.unique(null).switchTo(FEED_ELEMENT, null);
            assertNull(select(page, 6, -1, options).selector());
            assertNotNull(select(page, 6, -1, null).selector());
        }
    }

    @Test public void feedTargetChangesPreserveEveryConditionAndExplicitIgnore() {
        var ad = new TextCondition(Mode.CONTAINS, "Ad");
        var paid = new TextCondition(Mode.EXACT, "Sponsored");
        var unique = ElementSelectionOptions.unique(ad);
        var card = unique.switchTo(FEED_ROOT, null);
        assertEquals(unique.switchTo(FEED_ELEMENT, null).switchTo(FEED_ROOT, null), card);
        assertNull(card.text());
        assertNull(card.description());
        assertTrue(card.path());
        assertFalse(card.switchTo(UNIQUE, ad).path());
        assertEquals(ad, card.switchTo(UNIQUE, ad).text());
        for (var start : List.of(card.condition(false, null), card.condition(true, ad).condition(false, paid),
                new ElementSelectionOptions(ad, paid, true, false, FEED_ROOT, false, false))) {
            var element = start.switchTo(FEED_ELEMENT, null);
            assertEquals(start, element.switchTo(FEED_ROOT, null));
            assertEquals(start.text(), element.text());
            assertEquals(start.description(), element.description());
            assertEquals(start.path(), element.path());
            assertEquals(start.parent(), element.parent());
        }
    }

    @Test public void feedDescendantPathStartsAtAnchorEvenWhenTargetingEntireCard() {
        var nodes = List.of(new Node(-1, -1, "Root", "", "", "", null, false),
                new Node(0, 0, "List", PKG + ":id/feed", "", "", null, false),
                new Node(1, 0, "Card", "", "", "", 0, true),
                new Node(2, 5, "Box", "", "", "", null, false),
                new Node(3, 0, "Container", "", "", "", null, false),
                new Node(4, 2, "Label", "", "Ad", "", null, false),
                new Node(1, 1, "Card", "", "", "", 0, true),
                new Node(6, 5, "Box", "", "", "", null, false),
                new Node(7, 0, "Container", "", "", "", null, false),
                new Node(8, 2, "Label", "", "News", "", null, false),
                new Node(6, 0, "Container", "", "", "", null, false),
                new Node(10, 2, "Label", "", "Ad", "", null, false));
        var page = new WindowSnapshot(PKG, Kind.ACTIVITY, PKG + "/.Main", null, "", "", nodes, true);
        var child = RuleCapture.condition(page, 5, 3, RuleCapture.evidenceOptions(nodes.get(5), true).structure(true));
        assertEquals(List.of(0, 2), child.path());
        var feed = RuleCapture.feed(page, 3, 2);
        for (var mode : List.of(FEED_ELEMENT, FEED_ROOT)) {
            var options = ElementSelectionOptions.unique(null).switchTo(mode, null);
            var draft = RuleCapture.select(page, 3, null, options, feed, child);
            assertEquals(List.of(mode == FEED_ROOT ? 2 : 3), draft.targets());
            var saved = (ElementRule) ActiveRules.decode(RuleCodec.encode(remove(page, draft)));
            assertEquals(List.of(5), saved.conditions().self().path());
            assertEquals(child, saved.conditions().descendant());
            assertEquals(draft.targets(), RuleCapture.targets(saved, page));
            var withoutPath = options.structure(true);
            assertNull(RuleCapture.select(page, 3, null, withoutPath, feed, null).selector());
            assertEquals(draft.targets(), RuleCapture.select(page, 3, null, withoutPath, feed, child).targets());
            assertNull(RuleCapture.select(page, 7, null, options, feed, child).selector());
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
        var result = select(page, 3, -1, options);
        assertEquals(List.of(2), result.targets());
        assertEquals(List.of(5), result.selector().conditions().self().path());
        assertEquals(Integer.valueOf(0), result.selector().item().viewType());
        var saved = remove(page, result);
        assertEquals(saved, ActiveRules.decode(RuleCodec.encode(saved)));
        assertTrue(ReferenceMatcher.locate(PKG, result.selector(), page).targets().isEmpty());
        assertNull(select(page, 7, -1, options).selector());
        assertNull(select(page, 1, -1, options).selector());
        assertEquals("ROOT_SELECTED", RuleCapture.feed(page, 2, 2).availability());

        var automatic = ElementSelectionOptions.unique(ad);
        var corresponding = automatic.switchTo(FEED_ELEMENT, null);
        assertNull(corresponding.text());
        assertTrue(corresponding.path());
        assertEquals(List.of(3, 7), select(page, 3, -1, corresponding).targets());
        var card = corresponding.switchTo(FEED_ROOT, null);
        assertNull(card.text());
        assertEquals(List.of(2, 6), select(page, 3, -1, card).targets());
        var base = select(page, 3, -1, corresponding);
        var mapped = RuleCapture.retarget(page, 3, base.selector(), Target.ITEM_ROOT);
        assertEquals(base.targets(), mapped.summary().mappedAnchors());
        assertEquals(base.selector(), RuleCapture.retarget(page, 3, mapped.selector(), Target.ELEMENT).selector());
        var shifted = new ArrayList<>(nodes);
        shifted.set(3, new Node(2, 4, "Label", "", "Ad", "paid", null, false));
        var changed = new WindowSnapshot(pkg, Kind.ACTIVITY, page.host(), null, "", "", shifted, true);
        assertNotNull(select(changed, 3, -1, card).selector());
        assertNull(RuleCapture.retarget(changed, 3, base.selector(), Target.ITEM_ROOT).selector());
        assertNull(card.condition(true, null).switchTo(UNIQUE, ad).text());
        assertEquals(ad, automatic.condition(true, ad).switchTo(FEED_ELEMENT, null).text());

        var duplicate = new ArrayList<>(nodes);
        duplicate.add(new Node(0, 6, "List", pkg + ":id/feed", "", "", null, false));
        var two = new WindowSnapshot(pkg, Kind.ACTIVITY, page.host(), null, "", "", duplicate, true);
        assertTrue(checkFeedHints(two)[3]);
        var scoped = select(two, 3, -1, corresponding);
        assertEquals(List.of(3), scoped.selector().item().container().path());
        assertEquals(List.of(3, 7), scoped.targets());
        assertTrue(RuleCapture.targets(saved, two).isEmpty());
        duplicate.set(2, new Node(1, 0, "Card", "", "", "", null, true));
        var unknown = new WindowSnapshot(pkg, Kind.ACTIVITY, page.host(), null, "", "", duplicate, true);
        assertEquals("BINDING_UNKNOWN", RuleCapture.feed(unknown, 3, 2).availability());
        assertNull(select(unknown, 3, -1, corresponding).selector());
    }

    @Test public void listWithoutHoldersStopsFeedHintsEvenWhenItIsTheCardRoot() {
        for (boolean dual : List.of(false, true)) {
            var nodes = List.of(new Node(-1, -1, "Root", "", "", "", null, false),
                    new Node(0, 0, "List", PKG + ":id/outer", "", "", null, false),
                    new Node(1, 0, "Card", "", "", "", 0, true, dual),
                    new Node(2, 0, "Box", "", "", "", null, false, !dual),
                    new Node(3, 0, "Label", "", "Ad", "", null, false));
            var page = new WindowSnapshot(PKG, Kind.ACTIVITY, PKG + "/.Main", null, "", "", nodes, true);
            assertArrayEquals(new boolean[nodes.size()], checkFeedHints(page));
            assertNotNull(select(page, 4, -1, null).selector());
        }
    }
}
