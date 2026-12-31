package com.firesahc.xposed.godmodepro.backup;

import com.firesahc.xposed.godmodepro.backup.RuleArchive.App;
import com.firesahc.xposed.godmodepro.backup.RuleArchive.Picture;
import com.firesahc.xposed.godmodepro.backup.RuleArchive.Row;
import com.firesahc.xposed.godmodepro.backup.RuleImportPlanner.Kind;
import com.firesahc.xposed.godmodepro.backup.RuleImportPlanner.Local;
import com.firesahc.xposed.godmodepro.preview.PreviewRegion;
import com.firesahc.xposed.godmodepro.rule.Rule;
import com.firesahc.xposed.godmodepro.rule.Rule.*;
import com.firesahc.xposed.godmodepro.rule.RuleCodec;

import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static com.firesahc.xposed.godmodepro.backup.RuleImportPlanner.plan;
import static org.junit.Assert.*;

public class RuleImportPlannerTest {
    private static final String PKG = "com.example";
    private record Existing(Rule rule, boolean enabled, boolean hasPreview) implements Local {}

    private static Rule rule(int id, String text) {
        return new WindowRule(new UUID(0, id).toString(), PKG,
                new WindowSelector(Rule.Kind.DIALOG, PKG + "/.Main", null,
                        new TextCondition(Mode.EXACT, text), null, null));
    }

    private static String key(Rule rule) { return rule.packageName() + "/" + rule.id(); }

    private static RuleArchive archive(boolean full, Row... rows) {
        return new RuleArchive(List.of(new App(PKG, full, List.of(rows))), true, List.of());
    }

    @Test public void mergeKeepsLocalOrderAndAppendsOnlySelectedRulesInArchiveOrder() {
        Rule original = rule(1, "本地规则");
        Rule first = rule(3, "第一条");
        Rule second = rule(2, "第二条");
        var archive = archive(true, new Row(first, true, null), new Row(rule(4, "未选中"), true, null),
                new Row(second, false, null));
        var result = plan(List.of(new Existing(original, false, true)), archive,
                Set.of(key(second), key(first)), false, Set.of());
        assertTrue(result.errors().isEmpty());
        assertEquals(2, result.changes());
        assertEquals(List.of(new Row(original, false, null), new Row(first, true, null),
                new Row(second, false, null)), result.batches().get(0).after());
        assertTrue(result.items().stream().allMatch(item -> item.kind() == Kind.ADD && item.applied()));
    }

    @Test public void stateAndDefinitionChangesNeedIndividualConsent() {
        Rule original = rule(1, "原始");
        Rule replacement = rule(1, "替换");
        Rule toggle = rule(2, "切换");
        List<Local> local = List.of(new Existing(original, true, true), new Existing(toggle, false, false));
        var archive = archive(true, new Row(replacement, true, null), new Row(toggle, true, null));
        Set<String> keys = Set.of(key(original), key(toggle));
        var keep = plan(local, archive, keys, false, Set.of());
        assertEquals(0, keep.changes());
        assertTrue(keep.items().stream().anyMatch(i -> i.kind() == Kind.STATE && !i.applied()));
        assertTrue(keep.items().stream().anyMatch(i -> i.kind() == Kind.CONFLICT && !i.applied()));
        var some = plan(local, archive, keys, false, Set.of(key(original)));
        assertEquals(1, some.changes());
        assertEquals(List.of(new Row(replacement, true, null), new Row(toggle, false, null)),
                some.batches().get(0).after());
        var both = plan(local, archive, keys, false, keys);
        assertEquals(2, both.changes());
        assertEquals(archive.apps().get(0).rows(), both.batches().get(0).after());
    }

    @Test public void duplicateBehaviorWithAnotherIdIsSkippedEvenWhenDisabled() {
        Rule old = rule(1, "重复操作");
        Rule incoming = rule(2, "重复操作");
        var result = plan(List.of(new Existing(old, false, false)), archive(false, new Row(incoming, true, null)),
                Set.of(key(incoming)), false, Set.of());
        assertEquals(Kind.DUPLICATE, result.items().get(0).kind());
        assertFalse(result.items().get(0).applied());
        assertEquals(0, result.changes());
    }

    @Test public void sameDefinitionOnlyFillsMissingPreview() {
        Rule old = rule(1, "规则预览");
        var picture = new Picture(new File("preview.webp"), PreviewRegion.WINDOW);
        var archive = archive(true, new Row(old, true, picture));
        for (boolean hasPicture : new boolean[]{true, false}) {
            var result = plan(List.of(new Existing(old, true, hasPicture)), archive,
                    Set.of(key(old)), false, Set.of());
            assertEquals(Kind.SAME, result.items().get(0).kind());
            assertEquals(hasPicture ? 0 : 1, result.pictures());
        }
    }

    @Test public void replaceRequiresFullSelectionAndShowsRemovedRules() {
        Rule removed = rule(1, "仅本地存在");
        Rule first = rule(3, "第一条");
        Rule second = rule(2, "第二条");
        List<Local> local = List.of(new Existing(removed, true, true), new Existing(second, true, false));
        Row one = new Row(first, true, null);
        Row two = new Row(second, true, null);
        Set<String> all = Set.of(key(first), key(second));
        assertFalse(plan(local, archive(false, one, two), all, true, Set.of()).errors().isEmpty());
        assertFalse(plan(local, archive(true, one, two), Set.of(key(first)), true, Set.of()).errors().isEmpty());
        var result = plan(local, archive(true, one, two), all, true, Set.of());
        assertTrue(result.errors().isEmpty());
        assertTrue(result.items().stream().anyMatch(i -> i.kind() == Kind.DELETE && i.applied()
                && i.incoming() == null && removed.equals(i.original())));
        assertEquals(List.of(one, two), result.batches().get(0).after());
    }

    @Test public void restoreOrderAloneIsAChangeAndOtherAppsStayOutOfScope() {
        Rule first = rule(1, "第一条");
        Rule second = rule(2, "第二条");
        Rule other = new WindowRule(first.id(), "com.other", new WindowSelector(Rule.Kind.DIALOG,
                "com.other/.Main", null, new TextCondition(Mode.EXACT, "其他应用"), null, null));
        List<Local> local = List.of(new Existing(first, true, false), new Existing(second, true, false),
                new Existing(other, true, false));
        var archive = archive(true, new Row(second, true, null), new Row(first, true, null));
        var result = plan(local, archive, Set.of(key(first), key(second)), true, Set.of());
        assertTrue(result.errors().isEmpty());
        assertTrue(result.changes() > 0);
        assertEquals(1, result.batches().size());
        assertEquals(archive.apps().get(0).rows(), result.batches().get(0).after());
        assertFalse(plan(local, archive, Set.of(key(other)), false, Set.of()).errors().isEmpty());
    }

    @Test public void adoptedConflictCannotDuplicateAnotherLocalBehavior() {
        Rule replacement = rule(1, "已存在");
        List<Local> local = List.of(new Existing(rule(1, "旧值"), true, false),
                new Existing(rule(2, "已存在"), false, false));
        var result = plan(local, archive(false, new Row(replacement, true, null)),
                Set.of(key(replacement)), false, Set.of(key(replacement)));
        assertTrue(result.errors().contains("DUPLICATE_BEHAVIOR:" + PKG));
    }

    @Test public void adoptedReplacementFreesOldBehaviorRegardlessOfArchiveOrder() {
        Rule old = rule(1, "原行为");
        Row replacement = new Row(rule(1, "新行为"), true, null);
        Row moved = new Row(rule(2, "原行为"), true, null);
        for (var source : List.of(archive(true, replacement, moved), archive(true, moved, replacement))) {
            var result = plan(List.of(new Existing(old, true, false)), source,
                    Set.of(key(old), key(moved.rule())), false, Set.of(key(old)));
            assertTrue(result.errors().isEmpty());
            assertEquals(2, result.changes());
            assertEquals(List.of(replacement, moved), result.batches().get(0).after());
        }
    }

    @Test public void finalSnapshotBudgetIncludesDisabledRows() {
        List<Local> local = new ArrayList<>();
        String title = "文字".repeat(120);
        int available = RuleCodec.MAX_SNAPSHOT_LENGTH;
        for (int i = 0; ; i++) {
            Rule next = rule(i, title + i);
            available -= RuleCodec.encode(next).length();
            if (available < 0) {
                var result = plan(local, archive(false, new Row(next, false, null)),
                        Set.of(key(next)), false, Set.of());
                assertTrue(result.errors().contains("SNAPSHOT_TOO_LONG:" + PKG));
                return;
            }
            local.add(new Existing(next, false, false));
        }
    }
}
