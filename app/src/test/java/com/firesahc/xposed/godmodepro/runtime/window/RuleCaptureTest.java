package com.firesahc.xposed.godmodepro.runtime.window;

import com.firesahc.xposed.godmodepro.rule.ActiveRules;
import com.firesahc.xposed.godmodepro.rule.Rule;
import com.firesahc.xposed.godmodepro.rule.Rule.*;
import com.firesahc.xposed.godmodepro.rule.RuleCodec;
import com.firesahc.xposed.godmodepro.runtime.execution.RuleIndex;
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

    @Test public void capturePreviewReloadAndUndoUseSameConditions() {
        for (Kind kind : Kind.values()) {
            var initial = panel(kind, "", "消息 1");
            var next = panel(kind, "", "消息 2");
            ElementRule draft = (ElementRule) RuleCapture.create(initial, 1, false, false);
            assertNull(draft.element().text());
            assertTrue(RuleCapture.matches(draft, next, 1));
            assertFalse(RuleCapture.matches(RuleCapture.create(initial, 1, false, true), next, 1));
            RuleIndex index = new RuleIndex(PKG, List.of(RuleCodec.encode(draft)));
            var plan = index.evaluate(next, draft);
            assertEquals(Integer.valueOf(1), plan.previewTarget());
            assertEquals(plan.previewTarget(), plan.targets().get(draft.id()));
            for (Kind other : Kind.values()) if (other != kind)
                assertTrue(index.evaluate(panel(other, "", "消息 1"), null).targets().isEmpty());
            assertTrue(new RuleIndex(PKG, List.of()).evaluate(next, null).targets().isEmpty());
        }
    }

    @Test public void duplicateOrDifferentInstanceCannotConfirmDraft() {
        var first = panel(Kind.ACTIVITY, "", "A", "B");
        assertNull(RuleCapture.create(first, 1, false, false));
        Rule draft = RuleCapture.create(first, 1, false, true);
        assertTrue(RuleCapture.matches(draft, first, 1));
        assertFalse(RuleCapture.matches(draft, panel(Kind.ACTIVITY, "", "B", "A"), 1));
        assertFalse(RuleCapture.matches(draft, panel(Kind.ACTIVITY, "", "A", "A"), 1));
    }

    @Test public void loadingAndUnknownTitleCannotCloseAndDifferentTitleFailsRecheck() {
        assertTrue(RuleCapture.heading("android:id/alertTitle"));
        assertTrue(RuleCapture.heading(PKG + ":id/sample_title"));
        assertFalse(RuleCapture.heading(PKG + ":id/subtitle"));
        assertNull(RuleCapture.create(panel(Kind.DIALOG, "正在载入…"), -1, true, false));
        assertNull(RuleCapture.create(panel(Kind.DIALOG, null), -1, true, false));
        Rule draft = RuleCapture.create(panel(Kind.DIALOG, "发现新版本"), -1, true, false);
        RuleIndex index = new RuleIndex(PKG, List.of(RuleCodec.encode(draft)));
        assertTrue(index.evaluate(panel(Kind.DIALOG, "发现新版本"), null).closeMatched());
        assertFalse(index.evaluate(panel(Kind.DIALOG, "确认删除"), null).closeMatched());
        assertFalse(index.evaluate(panel(Kind.DIALOG, "正在载入…"), null).closeMatched());
    }

    @Test public void untitledPopupRequiresExplicitMarkerForDismissal() {
        var menu = panel(Kind.POPUP, "", "检查更新");
        assertNull(RuleCapture.create(menu, -1, true, false));
        Rule draft = RuleCapture.create(menu, 1, true, false);
        assertTrue(draft.closesWindow());
        assertTrue(RuleCapture.matches(draft, menu, -1));
        assertFalse(RuleCapture.matches(draft, panel(Kind.POPUP, "", "其他"), -1));
    }

    @Test public void genericHeadingNeedsAdditionalEvidenceAndCannotLoseItOnSave() {
        var initial = panel(Kind.DIALOG, "提示", "检查更新");
        assertThrows(IllegalArgumentException.class, () -> RuleCapture.create(initial, -1, true, false));
        Rule draft = RuleCapture.create(initial, 1, true, false);
        assertTrue(draft.label().contains("检查更新"));
        assertFalse(RuleCapture.matches(draft, panel(Kind.DIALOG, "提示", "删除"), -1));
        assertFalse(RuleCapture.matches(draft, panel(Kind.DIALOG, "提示"), -1));
    }

    @Test public void futurePoliciesCannotBeActivatedByEncodedRows() {
        ElementRule draft = (ElementRule) RuleCapture.create(panel(Kind.ACTIVITY, "", "A"), 1, false, true);
        String all = RuleCodec.encode(new ElementRule(draft.id(), PKG, draft.window(), null,
                draft.element(), Cardinality.ALL, Target.ELEMENT));
        assertThrows(IllegalArgumentException.class, () -> ActiveRules.decode(all));
        assertThrows(IllegalArgumentException.class, () -> new RuleIndex(PKG, List.of(all)));
    }
}
