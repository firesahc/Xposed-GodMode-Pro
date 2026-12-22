package com.firesahc.xposed.godmodepro.runtime.execution;

import com.firesahc.xposed.godmodepro.rule.RuleDefinition;
import com.firesahc.xposed.godmodepro.rule.RuleDefinition.Element;
import com.firesahc.xposed.godmodepro.rule.RuleDefinition.WindowSelector;

import org.junit.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.Assert.*;

public class RuleIndexTest {
    private static final String PKG = "example.app";
    private static final Element LEFT = new Element("Button", "example.app:id/left", "点击测试");
    private static final Element RIGHT = new Element("Button", "example.app:id/right", "点击测试");

    private static WindowSelector window(String kind, String title) {
        return new WindowSelector(kind, PKG + "/.Main", "Panel", title, "相似内容");
    }

    private static String rule(WindowSelector window, Element target) {
        return new RuleDefinition(UUID.randomUUID().toString(), PKG, window, target).encode();
    }

    @Test public void closeOnlyWhenExpectedTitleAndWindowMatch() {
        for (String kind : List.of("DIALOG", "POPUP")) {
            WindowSelector update = window(kind, "发现新版本");
            String rule = rule(update, null);
            RuleIndex index = new RuleIndex(PKG, List.of(rule));
            assertTrue(index.watches(kind));
            assertNull(index.effects(window(kind, "确认删除")));
            assertNull(index.effects(window(kind, "正在载入…")));
            assertNull(index.effects(window("POPUP".equals(kind) ? "DIALOG" : "POPUP", "发现新版本")));
            assertTrue(index.effects(update).closes());
            assertThrows(IllegalArgumentException.class, () -> new RuleIndex("example.other", List.of(rule)));
        }
    }

    @Test public void wholeWindowTakesPrecedenceAndRemovingOneOwnerDoesNotRestoreOthers() {
        WindowSelector panel = window("POPUP", "发现新版本");
        String a = rule(panel, LEFT);
        String b = rule(panel, LEFT);
        String close = rule(panel, null);
        RuleIndex.Effects both = new RuleIndex(PKG, List.of(a, b, close)).effects(panel);
        assertTrue(both.closes());
        assertFalse(both.hides(LEFT));
        RuleIndex.Effects hidden = new RuleIndex(PKG, List.of(a, b)).effects(panel);
        assertTrue(hidden.hides(LEFT));
        assertFalse(hidden.hides(RIGHT));
        assertTrue(new RuleIndex(PKG, List.of(a)).effects(panel).hides(LEFT));
        assertNull(new RuleIndex(PKG, List.of()).effects(panel));
    }

    @Test public void restoringVisibilityOnlyTouchesModuleOwnedValues() {
        class Item { int visibility; int writes; }
        VisibilityLedger<Item> ledger = new VisibilityLedger<>(new VisibilityLedger.Access<>() {
            @Override public boolean visible(Item v) { return v.visibility == 0; }
            @Override public boolean hidden(Item v) { return v.visibility == 8; }
            @Override public void setHidden(Item v, boolean hidden) {
                v.visibility = hidden ? 8 : 0;
                v.writes++;
            }
        });
        Item owned = new Item();
        Item hostHidden = new Item();
        hostHidden.visibility = 8;
        ledger.reconcile(Set.of(owned, hostHidden));
        ledger.reconcile(Set.of(owned, hostHidden));
        assertTrue(ledger.owns(owned));
        assertFalse(ledger.owns(hostHidden));
        assertEquals(1, owned.writes);
        owned.visibility = 4;
        ledger.reconcile(Set.of());
        assertEquals(4, owned.visibility);
        assertEquals(8, hostHidden.visibility);
        assertEquals(0, hostHidden.writes);
        owned.visibility = 0;
        ledger.reconcile(Set.of(owned));
        ledger.reconcile(Set.of());
        assertEquals(0, owned.visibility);
        assertEquals(3, owned.writes);
    }
}
