package com.firesahc.xposed.godmodepro.rule;

import com.firesahc.xposed.godmodepro.rule.Rule.*;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.*;

public class RuleTest {
    private static final String ID = "00000000-0000-0000-0000-000000000001";
    private static final String PKG = "com.example";
    private static final String HOST = PKG + "/.Main";
    private static final WindowSelector ACTIVITY =
            new WindowSelector(Kind.ACTIVITY, HOST, null, null, null, null);

    private static ElementSelector resource(String name) {
        return new ElementSelector(null, name, null, null, null, null);
    }

    private static WindowRule close(TextCondition title, ElementSelector evidence) {
        return new WindowRule(ID, PKG, new WindowSelector(Kind.DIALOG, HOST, "Dialog", title, null,
                evidence == null ? null : new ElementConditions(evidence, null)));
    }

    @Test public void descendantsOnlyNarrowDismissalEligibility() {
        var box = new ElementSelector("Box", null, null, null, null, null);
        var badge = new ElementSelector("Badge", PKG + ":id/update_version", null, null, null, null);
        var weak = new WindowSelector(Kind.POPUP, HOST, null, null, null, new ElementConditions(box, badge));
        assertThrows(IllegalArgumentException.class, () -> new WindowRule(ID, PKG, weak));
        var loading = new ElementSelector("Badge", null, new TextCondition(Mode.EXACT, "加载中…"), null, null, null);
        var strong = new WindowSelector(Kind.POPUP, HOST, null, null, null, new ElementConditions(badge, loading));
        assertThrows(IllegalArgumentException.class, () -> ActiveRules.validate(new WindowRule(ID, PKG, strong)));
    }

    @Test public void closeNeedsSpecificEvidence() {
        assertThrows(IllegalArgumentException.class, () -> new WindowRule(ID, PKG, ACTIVITY));
        assertThrows(IllegalArgumentException.class, () -> close(null, null));
        for (String generic : List.of("温馨提示", "提示", "加载中…", "Loading...", "正在载入", "确定")) {
            assertThrows(IllegalArgumentException.class, () -> close(new TextCondition(Mode.EXACT, generic), null));
        }
        assertThrows(IllegalArgumentException.class, () -> close(new TextCondition(Mode.PREFIX, "版本"), null));
        for (String name : List.of("android:id/button1", "other.app:id/ad", PKG + ":id/btn_ok",
                PKG + ":id/button1", PKG + ":id/close", PKG + ":id/title")) {
            assertThrows(IllegalArgumentException.class, () -> close(null, resource(name)));
        }
        close(new TextCondition(Mode.EXACT, "发现新版本"), null);
        close(null, resource(PKG + ":id/update_version"));
    }

    @Test public void structureDoesNotUpgradeGenericOrPartialDismissalEvidence() {
        for (var text : List.of(new TextCondition(Mode.EXACT, "确定"), new TextCondition(Mode.PREFIX, "更新"))) {
            var marker = new ElementSelector("TextView", null, text, null, List.of(0, 2), "Box");
            assertThrows(IllegalArgumentException.class, () -> close(null, marker));
            ActiveRules.validate(close(new TextCondition(Mode.EXACT, "更新说明"), marker));
        }
    }

    @Test public void sameWindowCanSupportElementsWithoutDismissalEvidence() {
        WindowSelector popup = new WindowSelector(Kind.POPUP, HOST, null, null, null, null);
        ElementSelector button = resource(PKG + ":id/close");
        assertThrows(IllegalArgumentException.class, () -> new WindowRule(ID, PKG, popup));
        new ElementRule(ID, PKG, popup, null, button, Target.ELEMENT);
        assertThrows(IllegalArgumentException.class, () ->
                new ElementRule(ID, PKG, popup, null, button, Target.ITEM_ROOT));
        assertThrows(IllegalArgumentException.class, () ->
                new ElementRule(ID, "other", popup, null, button, Target.ELEMENT));
    }

    @Test public void modifyRequiresBoundedNonEmptyPatch() {
        assertThrows(IllegalArgumentException.class,
                () -> new Modify(null, null, null, null, null, null));
        for (float invalid : new float[]{Float.NaN, Float.POSITIVE_INFINITY, -0.01f, 1.1f})
            assertThrows(IllegalArgumentException.class,
                    () -> new Modify(null, null, invalid, null, null, null));
        for (float invalid : new float[]{Float.NaN, Float.NEGATIVE_INFINITY, 0f, 513f})
            assertThrows(IllegalArgumentException.class,
                    () -> new Modify(null, null, null, invalid, null, null));
        assertThrows(IllegalArgumentException.class,
                () -> new Modify(-1, null, null, null, null, null));
        assertThrows(IllegalArgumentException.class,
                () -> new Modify(null, 8193, null, null, null, null));
        assertThrows(IllegalArgumentException.class,
                () -> new Modify(null, null, null, null, "a".repeat(513), null));
        assertEquals(Float.valueOf(0f), new Modify(0, 0, -0f, 512f, "", null).alpha());
    }

    @Test public void rejectEmptyAndInvalidConditionsAndFreezePath() {
        assertThrows(IllegalArgumentException.class, () -> resource(null));
        assertThrows(IllegalArgumentException.class, () -> resource(" "));
        assertThrows(IllegalArgumentException.class, () -> new TextCondition(Mode.CONTAINS, "  "));
        for (List<Integer> path : List.of(List.<Integer>of(), List.of(-1), List.of(65536),
                Collections.nCopies(65, 0))) {
            assertThrows(IllegalArgumentException.class, () ->
                    new ElementSelector(null, null, null, null, path, null));
        }
        List<Integer> input = new ArrayList<>(List.of(0, 2));
        ElementSelector selector = new ElementSelector(null, null, null, null, input, null);
        input.clear();
        assertEquals(List.of(0, 2), selector.path());
        assertThrows(UnsupportedOperationException.class, () -> selector.path().clear());
    }
}
