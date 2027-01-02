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
            new WindowSelector(Kind.ACTIVITY, HOST, null, List.of());

    private static ElementSelector resource(String name) {
        return new ElementSelector(null, name, null, null, null, null);
    }

    private static ElementConditions exact(String value) {
        return new ElementConditions(new ElementSelector("Label", null, new TextCondition(Mode.EXACT, value),
                null, null, null), null);
    }

    private static WindowRule close(ElementConditions... features) {
        return new WindowRule(ID, PKG, new WindowSelector(Kind.DIALOG, HOST, "Dialog", List.of(features)));
    }

    @Test public void acceptanceIsIndependentOfLanguageAndResourceNames() {
        for (String text : List.of("确认", "提示", "加载中…", "Loading...", "OK", "OK!", "読み込み中", "123")) {
            var content = exact(text);
            assertThrows(IllegalArgumentException.class, () -> close(content));
            for (String name : List.of("title", "btn_ok", "close", "a", "version_info")) {
                var marker = new ElementConditions(resource(PKG + ":id/" + name), null);
                ActiveRules.validate(close(content, marker));
            }
            ActiveRules.validate(close(content, exact("another")));
        }
    }

    @Test public void descendantsCannotSupplyMissingAnchorEvidence() {
        var box = new ElementSelector("Box", null, null, null, null, null);
        var weak = new ElementConditions(box, exact("加载中…").self());
        assertThrows(IllegalArgumentException.class, () -> close(weak, exact("提示")));
        var badge = new ElementSelector("Badge", PKG + ":id/button1", null, null, null, null);
        var strong = new ElementConditions(badge, exact("加载中…").self());
        var other = new ElementConditions(resource(PKG + ":id/title"), null);
        assertThrows(IllegalArgumentException.class, () -> close(strong, other));
        ActiveRules.validate(close(strong, exact("提示")));
    }

    @Test public void dismissalNeedsTwoQualifiedAnchorsIncludingExactContent() {
        assertThrows(IllegalArgumentException.class, () -> new WindowRule(ID, PKG, ACTIVITY));
        var activity = new WindowSelector(Kind.ACTIVITY, HOST, null, List.of(exact("A"), exact("B")));
        assertThrows(IllegalArgumentException.class, () -> new WindowRule(ID, PKG, activity));
        assertThrows(IllegalArgumentException.class, () -> close());
        for (String name : List.of("android:id/button1", "other.app:id/ad", PKG + ":id/", PKG + ":id/a/b")) {
            var weak = new ElementConditions(resource(name), null);
            assertThrows(IllegalArgumentException.class, () -> close(exact("确认"), weak));
        }
        var partial = new ElementSelector("Label", null, new TextCondition(Mode.PREFIX, "更新"), null,
                List.of(0, 2), "Box");
        assertThrows(IllegalArgumentException.class, () -> close(exact("关闭"), new ElementConditions(partial, null)));
        var description = new ElementSelector("Icon", null, null, new TextCondition(Mode.EXACT, "关闭"), null, null);
        ActiveRules.validate(close(new ElementConditions(description, null),
                new ElementConditions(resource(PKG + ":id/close"), null)));
    }

    @Test public void windowFeaturesAreBoundedFrozenAndCanonical() {
        var a = exact("A");
        var b = exact("B");
        var input = new ArrayList<>(List.of(b, a));
        var window = new WindowSelector(Kind.DIALOG, HOST, "Dialog", input);
        input.clear();
        assertEquals(List.of(a, b), window.features());
        assertThrows(UnsupportedOperationException.class, () -> window.features().clear());
        assertEquals(close(a, b), close(b, a));
        assertThrows(IllegalArgumentException.class, () -> close(a, a));
        assertThrows(IllegalArgumentException.class, () -> close(a, b, exact("C")));
        var type = new ElementSelector("Box", null, null, null, null, null);
        assertThrows(IllegalArgumentException.class, () -> new WindowSelector(Kind.POPUP, HOST, "Popup",
                List.of(new ElementConditions(type, null))));
    }

    @Test public void sameWindowCanSupportElementsWithoutDismissalEvidence() {
        WindowSelector popup = new WindowSelector(Kind.POPUP, HOST, null, List.of());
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
