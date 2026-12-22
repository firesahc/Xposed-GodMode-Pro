package com.firesahc.xposed.godmodepro.storage;

import com.firesahc.xposed.godmodepro.rule.RuleDefinition;
import com.firesahc.xposed.godmodepro.storage.RuleStorageService.Request;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class RuleStorageServiceTest {
    private static final String APP = "example.target";
    private final ArrayList<String> rules = new ArrayList<>();

    private static String uuid() {
        return UUID.randomUUID().toString();
    }

    private static RuleDefinition dialog(String title) {
        return new RuleDefinition(uuid(), APP,
                new RuleDefinition.WindowSelector("DIALOG", APP + "/Main", "Dialog", title, ""), null);
    }

    private static Request add(RuleDefinition rule) {
        return new Request(APP, uuid(), rule.encode(), null);
    }

    @Test public void readDoesNotMutate() {
        rules.add(dialog("A").encode());
        var original = List.copyOf(rules);
        assertEquals("", new Request(APP, null, null, null).apply(rules, null));
        assertEquals(original, rules);
    }

    @Test public void replayCannotResurrectAfterUndo() {
        var rule = dialog("A");
        var save = add(rule);
        var undo = new Request(APP, uuid(), null, rule.id());
        assertEquals(rule.id(), save.apply(rules, null));
        assertEquals(rule.id(), save.apply(rules, save.fingerprint()));
        assertEquals(List.of(rule.encode()), rules);
        assertEquals(rule.id(), undo.apply(rules, null));
        assertEquals(rule.id(), undo.apply(rules, undo.fingerprint()));
        assertEquals(rule.id(), save.apply(rules, save.fingerprint()));
        assertTrue(rules.isEmpty());
    }

    @Test public void differentOperationWithSameRequestIdIsRejected() {
        var save = add(dialog("A"));
        var collision = new Request(APP, save.id(), dialog("B").encode(), null);
        assertThrows(IllegalStateException.class, () -> collision.apply(rules, save.fingerprint()));
        assertTrue(rules.isEmpty());
    }

    @Test public void duplicateSelectorsRejectedButDifferentElementAllowed() {
        var first = dialog("A");
        add(first).apply(rules, null);
        assertThrows(IllegalStateException.class, () -> add(dialog("A")).apply(rules, null));
        var button = new RuleDefinition(uuid(), APP, first.window(),
                new RuleDefinition.Element("Button", "example.target:id/open", ""));
        add(button).apply(rules, null);
        assertEquals(List.of(first.encode(), button.encode()), rules);
    }

    @Test public void malformedAndCrossPackageWritesRejected() {
        var entry = dialog("A");
        assertThrows(IllegalStateException.class, () -> new Request(APP, null, entry.encode(), null));
        assertThrows(IllegalStateException.class, () -> new Request(APP, uuid(), null, null));
        assertThrows(IllegalStateException.class, () -> new Request(APP, uuid(), entry.encode(), entry.id()));
        assertThrows(IllegalStateException.class, () -> new Request(APP, "invalid", entry.encode(), null));
        assertThrows(IllegalStateException.class, () -> new Request("another.app", uuid(), entry.encode(), null));
        rules.add(entry.encode());
        assertThrows(IllegalStateException.class, () ->
                new Request("another.app", null, null, null).apply(rules, null));
    }

    @Test public void snapshotLimitIsCheckedBeforeAWrite() {
        String suffix = "题".repeat(240);
        for (int i = 0; i < 100; i++) {
            var rule = dialog(i + suffix);
            if (rules.stream().mapToInt(String::length).sum() + rule.encode().length() > 64_000) {
                var original = List.copyOf(rules);
                assertThrows(IllegalStateException.class, () -> add(rule).apply(rules, null));
                assertEquals(original, rules);
                return;
            }
            rules.add(rule.encode());
        }
        throw new AssertionError("Test did not reach snapshot size limit");
    }

    @Test public void managerDefaultsToEnabledAndRespectsExplicitOverrides() {
        var rule = dialog("A");
        var enabled = new RuleManager.Entry(rule, true);
        assertEquals(enabled, RuleManager.Entry.read(APP, rule.encode(), Map.of()));
        assertEquals(enabled, RuleManager.Entry.read(APP, rule.encode(), Map.of(rule.id(), true)));
        assertEquals(new RuleManager.Entry(rule, false),
                RuleManager.Entry.read(APP, rule.encode(), Map.of(rule.id(), false)));
        assertThrows(IllegalStateException.class, () ->
                RuleManager.Entry.read("other.app", rule.encode(), Map.of()));
    }

    @Test public void albumPreviewPresenceIsIndependentOfEnabledState() {
        var withImage = dialog("A");
        var textOnly = dialog("B");
        var previews = Set.of(withImage.id());
        var states = Map.of(withImage.id(), false);
        var first = RuleManager.Entry.read(APP, withImage.encode(), states, previews);
        var second = RuleManager.Entry.read(APP, textOnly.encode(), states, previews);
        assertTrue(first.hasPreview());
        assertFalse(first.enabled());
        assertFalse(second.hasPreview());
        assertTrue(second.enabled());
    }

    @Test public void previewArrivalDoesNotMakeAnExistingEntryStale() {
        var rule = dialog("A");
        add(rule).apply(rules, null);
        var before = RuleManager.Entry.read(APP, rule.encode(), Map.of());
        var after = RuleManager.Entry.read(APP, rule.encode(), Map.of(), Set.of(rule.id()));
        assertFalse(before.hasPreview());
        assertTrue(after.hasPreview());
        before.verify(rules, Map.of());
        after.verify(rules, Map.of());
        new Request(APP, uuid(), null, rule.id()).apply(rules, null);
        assertThrows(IllegalStateException.class, () -> after.verify(rules, Map.of()));
    }

    @Test public void staleManagerActionsCannotRestoreOrOverwriteRules() {
        var rule = dialog("A");
        var entry = new RuleManager.Entry(rule, true);
        add(rule).apply(rules, null);
        add(dialog("B")).apply(rules, null);
        entry.verify(rules, Map.of());
        assertThrows(IllegalStateException.class, () -> entry.verify(rules, Map.of(rule.id(), false)));
        rules.remove(rule.encode());
        assertThrows(IllegalStateException.class, () -> entry.verify(rules, Map.of()));
    }
}
