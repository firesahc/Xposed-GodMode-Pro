package com.firesahc.xposed.godmodepro.storage;

import com.firesahc.xposed.godmodepro.rule.Rule;
import com.firesahc.xposed.godmodepro.rule.Rule.*;
import com.firesahc.xposed.godmodepro.rule.RuleCodec;
import static com.firesahc.xposed.godmodepro.rule.RuleCodec.encode;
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

    private static WindowRule dialog(String title) {
        return new WindowRule(uuid(), APP, new WindowSelector(Kind.DIALOG, APP + "/Main",
                "Dialog", List.of(
                        new Rule.ElementConditions(new Rule.ElementSelector("Label", null,
                                new Rule.TextCondition(Rule.Mode.EXACT, title), null, null, null), null),
                        new Rule.ElementConditions(new Rule.ElementSelector("Button", null,
                                new Rule.TextCondition(Rule.Mode.EXACT, "OK"), null, null, null), null))));
    }

    private static Request add(Rule rule) {
        return new Request(APP, uuid(), encode(rule), null);
    }

    @Test public void readDoesNotMutate() {
        rules.add(encode(dialog("A")));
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
        assertEquals(List.of(encode(rule)), rules);
        assertEquals(rule.id(), undo.apply(rules, null));
        assertEquals(rule.id(), undo.apply(rules, undo.fingerprint()));
        assertEquals(rule.id(), save.apply(rules, save.fingerprint()));
        assertTrue(rules.isEmpty());
    }

    @Test public void differentOperationWithSameRequestIdIsRejected() {
        var save = add(dialog("A"));
        var collision = new Request(APP, save.id(), encode(dialog("B")), null);
        assertThrows(IllegalStateException.class, () -> collision.apply(rules, save.fingerprint()));
        assertTrue(rules.isEmpty());
    }

    @Test public void duplicateSelectorsRejectedButDifferentElementAllowed() {
        var first = dialog("A");
        add(first).apply(rules, null);
        assertEquals(RuleCodec.Reason.DUPLICATE_BEHAVIOR,
                assertThrows(RuleCodec.Failure.class, () -> add(dialog("A")).apply(rules, null)).reason());
        var button = new ElementRule(uuid(), APP, first.window(), null,
                new ElementSelector("Button", "example.target:id/open", null, null, null, null),
                Target.ELEMENT);
        add(button).apply(rules, null);
        assertEquals(List.of(encode(first), encode(button)), rules);
    }

    @Test public void malformedAndCrossPackageWritesRejected() {
        var entry = dialog("A");
        assertThrows(IllegalStateException.class, () -> new Request(APP, null, encode(entry), null));
        assertThrows(IllegalStateException.class, () -> new Request(APP, uuid(), null, null));
        assertThrows(IllegalStateException.class, () -> new Request(APP, uuid(), encode(entry), entry.id()));
        assertThrows(IllegalStateException.class, () -> new Request(APP, "invalid", encode(entry), null));
        assertThrows(IllegalStateException.class, () -> new Request("another.app", uuid(), encode(entry), null));
        rules.add(encode(entry));
        assertEquals(RuleCodec.Reason.WRONG_PACKAGE, assertThrows(RuleCodec.Failure.class, () ->
                new Request("another.app", null, null, null).apply(rules, null)).reason());
    }

    @Test public void undoModificationKeepsRemovalWithSameSelector() {
        var button = new ElementRule(uuid(), APP, dialog("A").window(), null,
                new ElementSelector("Button", APP + ":id/open", null, null, null, null),
                Target.ELEMENT);
        var patch = new Modify(null, null, 0.5f, null, null, null);
        var modify = new ElementRule(uuid(), APP, button.selector(), patch);
        add(button).apply(rules, null);
        add(modify).apply(rules, null);
        var duplicate = new ElementRule(uuid(), APP, button.selector(), patch);
        assertEquals(RuleCodec.Reason.DUPLICATE_BEHAVIOR, assertThrows(RuleCodec.Failure.class,
                () -> add(duplicate).apply(rules, null)).reason());
        assertEquals(List.of(encode(button), encode(modify)), rules);
        new Request(APP, uuid(), null, modify.id()).apply(rules, null);
        assertEquals(List.of(encode(button)), rules);
    }

    @Test public void legacyRowsAndFutureCapabilitiesCannotBePublishedOrMutated() {
        var first = dialog("A");
        add(first).apply(rules, null);
        rules.add("AQ");
        var original = List.copyOf(rules);
        assertEquals(RuleCodec.Reason.UNSUPPORTED_VERSION, assertThrows(RuleCodec.Failure.class,
                () -> new Request(APP, null, null, null).apply(rules, null)).reason());
        assertThrows(RuleCodec.Failure.class, () -> add(dialog("B")).apply(rules, null));
        var future = new ElementRule(uuid(), APP, first.window(),
                new ItemScope(new ElementSelector("List", null, null, null, null, null), null, null),
                new ElementSelector("Button", "example.target:id/open", null, null, null, null),
                Target.ELEMENT);
        assertThrows(IllegalArgumentException.class, () -> add(future));
        assertEquals(original, rules);
    }

    @Test public void snapshotLimitIsCheckedBeforeAWrite() {
        String suffix = "题".repeat(240);
        for (int i = 0; i < 100; i++) {
            var rule = dialog(i + suffix);
            if (rules.stream().mapToInt(String::length).sum() + encode(rule).length() > 64_000) {
                var original = List.copyOf(rules);
                assertEquals(RuleCodec.Reason.SNAPSHOT_TOO_LONG,
                        assertThrows(RuleCodec.Failure.class, () -> add(rule).apply(rules, null)).reason());
                assertEquals(original, rules);
                return;
            }
            rules.add(encode(rule));
        }
        throw new AssertionError("Test did not reach snapshot size limit");
    }

    @Test public void managerDefaultsToEnabledAndRespectsExplicitOverrides() {
        var rule = dialog("A");
        var enabled = new RuleManager.Entry(rule, true);
        assertEquals(enabled, RuleManager.Entry.read(APP, encode(rule), Map.of()));
        assertEquals(enabled, RuleManager.Entry.read(APP, encode(rule), Map.of(rule.id(), true)));
        assertEquals(new RuleManager.Entry(rule, false),
                RuleManager.Entry.read(APP, encode(rule), Map.of(rule.id(), false)));
        assertThrows(IllegalStateException.class, () ->
                RuleManager.Entry.read("other.app", encode(rule), Map.of()));
    }

    @Test public void albumPreviewPresenceIsIndependentOfEnabledState() {
        var withImage = dialog("A");
        var textOnly = dialog("B");
        var previews = Set.of(withImage.id());
        var states = Map.of(withImage.id(), false);
        var first = RuleManager.Entry.read(APP, encode(withImage), states, previews);
        var second = RuleManager.Entry.read(APP, encode(textOnly), states, previews);
        assertTrue(first.hasPreview());
        assertFalse(first.enabled());
        assertFalse(second.hasPreview());
        assertTrue(second.enabled());
    }

    @Test public void previewArrivalDoesNotMakeAnExistingEntryStale() {
        var rule = dialog("A");
        add(rule).apply(rules, null);
        var before = RuleManager.Entry.read(APP, encode(rule), Map.of());
        var after = RuleManager.Entry.read(APP, encode(rule), Map.of(), Set.of(rule.id()));
        assertFalse(before.hasPreview());
        assertTrue(after.hasPreview());
        before.verify(rule, Map.of());
        after.verify(rule, Map.of());
        assertThrows(IllegalStateException.class, () -> after.verify(null, Map.of()));
    }

    @Test public void staleManagerActionsCannotRestoreOrOverwriteRules() {
        var rule = dialog("A");
        var entry = new RuleManager.Entry(rule, true);
        add(rule).apply(rules, null);
        add(dialog("B")).apply(rules, null);
        entry.verify(rule, Map.of());
        assertThrows(IllegalStateException.class, () -> entry.verify(rule, Map.of(rule.id(), false)));
        assertThrows(IllegalStateException.class, () -> entry.verify(dialog("B"), Map.of()));
        assertThrows(IllegalStateException.class, () -> entry.verify(null, Map.of()));
    }
}
