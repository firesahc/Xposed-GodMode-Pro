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
        var draft = RuleCapture.select(snapshot, 1, -1, new ElementSelectionOptions(text, null, false, false, false));
        return remove(snapshot, draft);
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
        var patch = new Modify(null, null, 0.4f, null, null, null, "Custom", null);
        var initial = RuleCapture.select(page, 2, -1, null);
        assertEquals("A", initial.selector().element().text().value());
        var all = new ElementSelectionOptions(null, null, false, false, true);
        var updated = RuleCapture.select(page, 2, 1, all);
        assertEquals(List.of(1, 2, 3), updated.targets());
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

    @Test public void editingRequiresPreviewForModifyBatchAndItems() {
        var single = new ElementSelectionOptions(null, null, false, false, false);
        var all = new ElementSelectionOptions(null, null, false, false, true);
        var item = new ElementSelectionOptions(null, null, false, false, false, true, false, false);
        var modify = new Modify(null, null, null, null, null, null, "", null);
        assertFalse(EditSession.needsPreview(all, null));
        assertFalse(EditSession.needsPreview(item, null));
        assertTrue(EditSession.needsPreview(single, modify));
        for (Remove remove : List.of(new Remove(false), new Remove(true))) {
            assertFalse(EditSession.needsPreview(single, remove));
            assertTrue(EditSession.needsPreview(all, remove));
            assertTrue(EditSession.needsPreview(item, remove));
        }
    }

    @Test public void duplicateOrDifferentInstanceCannotConfirmDraft() {
        var first = panel(Kind.ACTIVITY, "", "A", "B");
        assertNull(RuleCapture.select(first, 1, -1, new ElementSelectionOptions(null, null, false, false, false)).selector());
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
                draft.element(), Cardinality.ALL, Target.ELEMENT));
        assertThrows(IllegalArgumentException.class, () -> ActiveRules.decode(all));
        assertThrows(IllegalArgumentException.class, () -> new RuleIndex(PKG, List.of(all)));
    }

    @Test public void markerAndBatchAreIndependentAndAmbiguityIsExplicit() {
        var initial = panel(Kind.ACTIVITY, "", "VIP", "A", "A");
        var ambiguous = RuleCapture.select(initial, 2, 1, null);
        assertNull(ambiguous.selector());
        assertEquals(3, ambiguous.count());
        var all = new ElementSelectionOptions(new TextCondition(Mode.EXACT, "A"), null, false, false, true);
        var batch = RuleCapture.select(initial, 2, 1, all);
        assertEquals(2, batch.count());
        assertEquals(List.of(2, 3), batch.targets());
        var saved = remove(initial, batch);
        var reloaded = new RuleIndex(PKG, List.of(RuleCodec.encode(saved)));
        var plan = reloaded.evaluate(initial, saved);
        assertEquals(batch.targets(), plan.previewTargets());
        assertEquals(batch.targets(), plan.targets().get(saved.id()));
        assertTrue(RuleCapture.targets(saved, panel(Kind.ACTIVITY, "", "B", "A", "A")).isEmpty());
        assertFalse(RuleCapture.sameMarker(initial, 2, saved.window().contains()));
        assertNull(RuleCapture.select(initial, 1, -1, all).selector());
    }

    @Test public void structuralSelectionUsesActualChildPositionsAndNeverFallsBack() {
        Node root = new Node(-1, -1, "Root", "", "", "", null, false);
        Node parent = new Node(0, 3, "Row", "", "", "", null, false);
        Node icon = new Node(1, 5, "Icon", "", "", "", null, false);
        var initial = new WindowSnapshot(PKG, Kind.ACTIVITY, PKG + "/.Main", null, "", "",
                List.of(root, parent, icon), true);
        assertNull(RuleCapture.select(initial, 2, -1, null).selector());
        var draft = RuleCapture.select(initial, 2, -1, new ElementSelectionOptions(null, null, true, true, false));
        assertEquals(List.of(3, 5), draft.selector().element().path());
        assertEquals("Row", draft.selector().element().parentClass());
        var shifted = new WindowSnapshot(PKG, Kind.ACTIVITY, PKG + "/.Main", null, "", "",
                List.of(root, parent, new Node(1, 4, "Icon", "", "", "", null, false)), true);
        assertFalse(RuleCapture.matches(remove(initial, draft), shifted, 2));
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
        var options = new ElementSelectionOptions(ad, paid, true, true, false, true, true, true);
        var result = RuleCapture.select(page, 3, -1, options);
        assertEquals(List.of(2), result.targets());
        assertEquals(List.of(5), result.selector().element().path());
        assertEquals(Integer.valueOf(0), result.selector().item().viewType());
        var saved = remove(page, result);
        assertEquals(saved, ActiveRules.decode(RuleCodec.encode(saved)));
        assertThrows(IllegalArgumentException.class, () -> ReferenceMatcher.locate(PKG, result.selector(), page));
        var anyType = new ElementSelectionOptions(ad, paid, false, true, false, true, true, false);
        assertEquals(List.of(2, 4), RuleCapture.select(page, 3, -1, anyType).targets());
        assertNull(RuleCapture.select(page, 7, -1, anyType).selector());
        assertNull(RuleCapture.select(page, 1, -1, anyType).selector());
    }
}
