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
                        List.of(
                        new Rule.ElementConditions(new Rule.ElementSelector("Label", null,
                                new Rule.TextCondition(Rule.Mode.EXACT, text), null, null, null), null),
                        new Rule.ElementConditions(new Rule.ElementSelector("Button", null,
                                new Rule.TextCondition(Rule.Mode.EXACT, "OK"), null, null, null), null))));
    }

    private static String key(Rule rule) { return rule.packageName() + "/" + rule.id(); }

    private static RuleArchive archive(Row... rows) {
        return new RuleArchive(List.of(new App(PKG, List.of(rows))), List.of());
    }

    private static final Picture PICTURE = new Picture(new File("preview.webp"), PreviewRegion.WINDOW);

    @Test public void sameElementDifferentOperationIsAnAdditionInBothModes() {
        var original = new ElementRule(new UUID(0, 1).toString(), PKG,
                new WindowSelector(Rule.Kind.ACTIVITY, PKG + "/.Main", null, List.of()), null,
                new ElementSelector("TextView", PKG + ":id/title", null, null, null, null), Target.ELEMENT);
        var other = new ElementRule(new UUID(0, 2).toString(), PKG, original.selector(),
                new Modify(null, null, null, null, "替换", null));
        var incoming = new Row(other, true, PICTURE);
        var local = List.of(new Existing(original, true, true));
        for (boolean replace : new boolean[]{false, true}) {
            var result = plan(local, archive(incoming), Set.of(key(other)), replace);
            assertTrue(result.errors().isEmpty());
            assertEquals(Kind.ADD, result.items().get(0).kind());
            assertEquals(List.of(new Row(original, true, null), incoming), result.batches().get(0).after());
        }
    }

    @Test public void bothModesKeepLocalOrderAndAppendOnlySelectedNewRulesInArchiveOrder() {
        Rule original = rule(1, "本地规则");
        Rule first = rule(3, "第一条");
        Rule second = rule(2, "第二条");
        var archive = archive(new Row(first, true, PICTURE), new Row(rule(4, "未选中"), true, null),
                new Row(second, false, null));
        for (boolean replace : new boolean[]{false, true}) {
            var result = plan(List.of(new Existing(original, false, true)), archive,
                    Set.of(key(second), key(first)), replace);
            assertTrue(result.errors().isEmpty());
            assertEquals(2, result.changes());
            assertEquals(1, result.pictures());
            var batch = result.batches().get(0);
            assertEquals(Set.of(original.id()), batch.previewIds());
            assertEquals(List.of(new Row(original, false, null), new Row(first, true, PICTURE),
                    new Row(second, false, null)), batch.after());
            assertTrue(result.items().stream().allMatch(item -> item.kind() == Kind.ADD && item.applied()));
        }
    }

    @Test public void onlyOverwriteChangesDefinitionsAndStateWithoutDeletingUnselectedRules() {
        Rule original = rule(1, "原始");
        Rule replacement = rule(1, "替换");
        Rule toggle = rule(2, "切换");
        Rule untouched = rule(3, "未选");
        Rule other = rule(4, "仅本地");
        List<Local> local = List.of(new Existing(original, true, true), new Existing(toggle, false, false),
                new Existing(untouched, true, true), new Existing(other, false, false));
        var archive = archive(new Row(toggle, true, PICTURE), new Row(untouched, false, PICTURE),
                new Row(replacement, true, null));
        Set<String> keys = Set.of(key(original), key(toggle));
        var keep = plan(local, archive, keys, false);
        assertTrue(keep.errors().isEmpty());
        assertEquals(0, keep.changes());
        assertEquals(0, keep.pictures());
        assertEquals(keep.batches().get(0).before(), keep.batches().get(0).after());
        assertTrue(keep.items().stream().anyMatch(i -> i.kind() == Kind.STATE && !i.applied()));
        assertTrue(keep.items().stream().anyMatch(i -> i.kind() == Kind.CONFLICT && !i.applied()));

        var overwrite = plan(local, archive, keys, true);
        assertTrue(overwrite.errors().isEmpty());
        assertEquals(2, overwrite.changes());
        assertEquals(1, overwrite.pictures());
        assertEquals(List.of(new Row(replacement, true, null), new Row(toggle, true, PICTURE),
                new Row(untouched, true, null), new Row(other, false, null)), overwrite.batches().get(0).after());
    }

    @Test public void differentIdSameBehaviorKeepsIdentityAndOnlyOverwritesChangedState() {
        Rule old = rule(1, "重复操作");
        Rule incoming = rule(2, "重复操作");
        var local = List.of(new Existing(old, false, false));
        var keys = Set.of(key(incoming));
        for (boolean replace : new boolean[]{false, true}) {
            var same = plan(local, archive(new Row(incoming, false, PICTURE)), keys, replace);
            assertEquals(Kind.DUPLICATE, same.items().get(0).kind());
            assertEquals(0, same.changes());
            assertEquals(0, same.pictures());
            assertEquals(List.of(new Row(old, false, null)), same.batches().get(0).after());
            var result = plan(local, archive(new Row(incoming, true, PICTURE)), keys, replace);
            assertTrue(result.errors().isEmpty());
            var item = result.items().get(0);
            assertEquals(Kind.STATE, item.kind());
            assertEquals(old, item.original());
            assertEquals(key(incoming), item.key());
            assertEquals(replace, item.applied());
            assertEquals(replace ? 1 : 0, result.changes());
            assertEquals(replace ? 1 : 0, result.pictures());
            assertEquals(List.of(new Row(old, replace, replace ? PICTURE : null)), result.batches().get(0).after());
        }
    }

    @Test public void imageAloneNeverCreatesAChangeEvenWhenMissingLocally() {
        Rule old = rule(1, "规则预览");
        var archive = archive(new Row(old, true, PICTURE));
        for (boolean hasPicture : new boolean[]{true, false}) {
            for (boolean replace : new boolean[]{false, true}) {
                var result = plan(List.of(new Existing(old, true, hasPicture)), archive, Set.of(key(old)), replace);
                assertTrue(result.errors().isEmpty());
                assertEquals(Kind.SAME, result.items().get(0).kind());
                assertFalse(result.items().get(0).applied());
                assertEquals(0, result.changes());
                assertEquals(0, result.pictures());
                assertNull(result.batches().get(0).after().get(0).picture());
            }
        }
    }

    @Test public void missingLegacyImageBlocksOnlyActualRemovalOfLocalImage() {
        Rule old = rule(1, "原始");
        List<Local> local = List.of(new Existing(old, false, true));
        for (Rule incoming : List.of(old, rule(2, "原始"), rule(1, "新定义"))) {
            var keys = Set.of(key(incoming));
            var source = archive(new Row(incoming, true, null));
            var legacy = new RuleArchive(source.apps(), List.of(), true);
            assertEquals(List.of("LEGACY_PREVIEW:" + PKG), plan(local, legacy, keys, true).errors());
            assertTrue(plan(local, legacy, keys, false).errors().isEmpty());
            assertTrue(plan(local, source, keys, true).errors().isEmpty());
            assertTrue(plan(List.of(new Existing(old, false, false)), legacy, keys, true).errors().isEmpty());
            var withPicture = new RuleArchive(archive(new Row(incoming, true, PICTURE)).apps(), List.of(), true);
            assertEquals(1, plan(local, withPicture, keys, true).pictures());
        }
        var unchanged = new RuleArchive(archive(new Row(old, false, null)).apps(), List.of(), true);
        assertTrue(plan(local, unchanged, Set.of(key(old)), true).errors().isEmpty());
    }

    @Test public void archiveOrderAloneDoesNotChangeTheAlbumOrAffectOtherApps() {
        Rule first = rule(1, "第一条");
        Rule second = rule(2, "第二条");
        Rule other = new WindowRule(first.id(), "com.other", new WindowSelector(Rule.Kind.DIALOG,
                "com.other/.Main", null, List.of(
                        new Rule.ElementConditions(new Rule.ElementSelector("Label", null,
                                new Rule.TextCondition(Rule.Mode.EXACT, "其他应用"), null, null, null), null),
                        new Rule.ElementConditions(new Rule.ElementSelector("Button", null,
                                new Rule.TextCondition(Rule.Mode.EXACT, "OK"), null, null, null), null))));
        List<Local> local = List.of(new Existing(first, true, false), new Existing(second, true, false),
                new Existing(other, true, false));
        var archive = archive(new Row(second, true, null), new Row(first, true, null));
        var result = plan(local, archive, Set.of(key(first), key(second)), true);
        assertTrue(result.errors().isEmpty());
        assertEquals(0, result.changes());
        assertEquals(1, result.batches().size());
        assertEquals(result.batches().get(0).before(), result.batches().get(0).after());
        assertEquals(List.of("SELECTION"), plan(local, archive, Set.of(key(other)), false).errors());
        assertEquals(List.of("SELECTION"), plan(local, archive, Set.of(), true).errors());
    }

    @Test public void matchingOneIdAndAnotherRulesBehaviorBlocksOverwriteIncludingSwaps() {
        Rule original = rule(1, "旧值");
        Rule replacement = rule(1, "已存在");
        List<Local> local = List.of(new Existing(original, true, false), new Existing(rule(2, "已存在"), false, false));
        Row one = new Row(replacement, true, null);
        Row two = new Row(rule(2, "旧值"), true, null);
        var split = plan(local, archive(one), Set.of(key(replacement)), true);
        assertEquals(List.of("DUPLICATE_BEHAVIOR:" + PKG), split.errors());
        assertEquals(original, split.items().get(0).original());
        var keys = Set.of(key(replacement), key(two.rule()));
        var swap = plan(local, archive(one, two), keys, true);
        assertEquals(List.of("DUPLICATE_BEHAVIOR:" + PKG), swap.errors());
        var keep = plan(local, archive(one, two), keys, false);
        assertTrue(keep.errors().isEmpty());
        assertEquals(0, keep.changes());
    }

    @Test public void twoRowsCannotBothClaimOneLocalRuleRegardlessOfOrder() {
        Rule old = rule(1, "原行为");
        Row replacement = new Row(rule(1, "新行为"), true, null);
        Row moved = new Row(rule(2, "原行为"), true, null);
        for (var source : List.of(archive(replacement, moved), archive(moved, replacement))) {
            var local = List.of(new Existing(old, true, false));
            var result = plan(local, source, Set.of(key(old), key(moved.rule())), true);
            assertEquals(List.of("DUPLICATE_BEHAVIOR:" + PKG), result.errors());
            var onlyOne = plan(local, source, Set.of(key(old)), true);
            assertTrue(onlyOne.errors().isEmpty());
            assertEquals(List.of(replacement), onlyOne.batches().get(0).after());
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
                var result = plan(local, archive(new Row(next, false, null)),
                        Set.of(key(next)), false);
                assertTrue(result.errors().contains("SNAPSHOT_TOO_LONG:" + PKG));
                return;
            }
            local.add(new Existing(next, false, false));
        }
    }
}
