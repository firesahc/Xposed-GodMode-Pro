package com.firesahc.xposed.godmodepro.runtime.execution;

import com.firesahc.xposed.godmodepro.rule.Rule;
import com.firesahc.xposed.godmodepro.rule.Rule.*;
import com.firesahc.xposed.godmodepro.rule.RuleCodec;
import com.firesahc.xposed.godmodepro.runtime.matching.IndexedMatcher;
import com.firesahc.xposed.godmodepro.runtime.matching.ReferenceMatcher;
import com.firesahc.xposed.godmodepro.runtime.observation.WindowSnapshot;
import com.firesahc.xposed.godmodepro.runtime.observation.WindowSnapshot.Node;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.Assert.*;

public class RuleIndexTest {
    private static final String PKG = "example.app";
    private static final String HOST = PKG + "/.Main";
    private static final TextCondition UPDATE = new TextCondition(Mode.EXACT, "发现新版本");
    private static final ElementSelector LEFT = new ElementSelector(
            "Button", PKG + ":id/left", null, null, null, null);
    private static final Node ROOT = new Node(-1, -1, "Root", "", "", "", null, false);
    private static final Node BUTTON = new Node(0, 0, "Button", LEFT.resource(), "点击", "", null, false);

    private static Node heading(String text) {
        return new Node(0, 1, "Heading", "", text, "", null, false);
    }

    private static ElementConditions headingCondition() {
        return new ElementConditions(new ElementSelector("Heading", null, UPDATE, null, null, null), null);
    }

    private static WindowSnapshot panel(Kind kind, String title) {
        return new WindowSnapshot(PKG, kind, HOST, "Panel", List.of(ROOT, BUTTON, heading(title)), true);
    }

    private static String id() { return UUID.randomUUID().toString(); }

    @Test public void windowOnlyDescendantsRequestObservationAndDoNotShareDifferentWindowEvidence() {
        var badge = new ElementSelector("Badge", null, UPDATE, null, null, null);
        var other = new ElementSelector("Badge", null, new TextCondition(Mode.EXACT, "广告"), null, null, null);
        var a = new WindowSelector(Kind.DIALOG, HOST, "Panel", List.of(new ElementConditions(LEFT, badge), headingCondition()));
        var b = new WindowSelector(Kind.DIALOG, HOST, "Panel", List.of(new ElementConditions(LEFT, other), headingCondition()));
        var close = new WindowRule(id(), PKG, a);
        var first = hide(a).withOperation(new Remove(true));
        var second = hide(b).withOperation(new Remove(true));
        var marker = new Node(1, 0, "Badge", "", UPDATE.value(), "", null, false);
        var snapshot = new WindowSnapshot(PKG, Kind.DIALOG, HOST, "Panel",
                List.of(ROOT, BUTTON, marker, heading(UPDATE.value())), true);
        for (Rule rule : List.of(close, first)) {
            var single = new RuleIndex(PKG, List.of(RuleCodec.encode(rule)));
            assertFalse(single.hasItems());
            assertFalse(single.hasEarlyCandidates());
            assertTrue(single.hasDescendants());
            assertTrue(single.requiresBindingObservation());
            assertTrue(single.evaluate(snapshot, second).previewTargets().isEmpty());
        }
        var rules = List.<Rule>of(close, first, second);
        var index = new RuleIndex(PKG, rules.stream().map(RuleCodec::encode).toList());
        checkAgainstReference(index, rules, snapshot, second, 3, 1);
        var plan = index.evaluate(snapshot, second);
        assertTrue(plan.closeMatched());
        assertEquals(Map.of(first.id(), List.of(1)), plan.targets());
        assertTrue(plan.previewTargets().isEmpty());
        var empty = new RuleIndex(PKG, List.of());
        assertEquals(List.of(1), empty.evaluate(snapshot, first).previewTargets());
        assertFalse(index.evaluate(panel(Kind.DIALOG, ""), first).closeMatched());
        var pending = new WindowSnapshot(PKG, Kind.DIALOG, HOST, "Panel", List.of(ROOT, BUTTON, marker, heading(null)), true);
        assertFalse(index.evaluate(pending, first).closeMatched());
        assertTrue(index.evaluate(pending, first).previewTargets().isEmpty());
    }

    @Test public void distinctDescendantConditionsDoNotShareTargetsOrRequireFeedRules() {
        var window = new WindowSelector(Kind.ACTIVITY, HOST, null, List.of());
        var badge = new ElementSelector("Badge", null, UPDATE, null, null, null);
        var other = new ElementSelector("Badge", null, new TextCondition(Mode.EXACT, "广告"), null, null, null);
        var first = new ElementRule(id(), PKG,
                new ElementTargetSelector(window, null, new ElementConditions(LEFT, badge), Target.ELEMENT), new Remove(true));
        var second = new ElementRule(id(), PKG,
                new ElementTargetSelector(window, null, new ElementConditions(LEFT, other), Target.ELEMENT), new Remove(true));
        var index = new RuleIndex(PKG, List.of(RuleCodec.encode(first), RuleCodec.encode(second)));
        assertFalse(index.hasItems());
        assertTrue(index.hasDescendants());
        assertTrue(index.requiresBindingObservation());
        var marker = new Node(1, 0, "Badge", "", UPDATE.value(), "", null, false);
        var snapshot = new WindowSnapshot(PKG, Kind.ACTIVITY, HOST, "", List.of(ROOT, BUTTON, marker), true);
        var plan = index.evaluate(snapshot, second);
        assertEquals(Map.of(first.id(), List.of(1)), plan.targets());
        assertTrue(plan.previewTargets().isEmpty());
        assertTrue(index.evaluate(panel(Kind.ACTIVITY, ""), first).targets().isEmpty());
    }

    @Test public void feedEvidenceAndTargetMappingBothParticipateInReuse() {
        var window = new WindowSelector(Kind.ACTIVITY, HOST, null, List.of());
        var item = new ItemScope(new ElementSelector("List", PKG + ":id/feed", null, null, null, null), "Card", 2);
        var badge = new ElementSelector("Badge", null, UPDATE, null, null, null);
        var conditions = new ElementConditions(LEFT, badge);
        var anchor = new ElementRule(id(), PKG,
                new ElementTargetSelector(window, item, conditions, Target.ELEMENT), new Remove(false));
        var card = new ElementRule(id(), PKG,
                new ElementTargetSelector(window, item, conditions, Target.ITEM_ROOT), new Remove(true));
        var other = new ElementRule(id(), PKG,
                new ElementTargetSelector(window, item, new ElementConditions(LEFT, LEFT), Target.ITEM_ROOT), new Remove(true));
        var rules = List.of(anchor, card, other);
        var index = new RuleIndex(PKG, rules.stream().map(RuleCodec::encode).toList());
        assertTrue(index.hasItems());
        assertTrue(index.hasDescendants());
        assertEquals(List.of(LEFT), index.collapseAnchors(Kind.ACTIVITY, HOST));
        var snapshot = new WindowSnapshot(PKG, Kind.ACTIVITY, HOST, "", List.of(ROOT,
                new Node(0, 0, "List", item.container().resource(), "", "", null, false),
                new Node(1, 0, "Card", "", "", "", 2, true),
                new Node(2, 0, "Button", LEFT.resource(), "", "", null, false),
                new Node(3, 0, "Badge", "", UPDATE.value(), "", null, false)), true);
        var plan = index.evaluate(snapshot, other);
        assertEquals(Map.of(anchor.id(), List.of(3), card.id(), List.of(2)), plan.targets());
        assertTrue(plan.previewTargets().isEmpty());
    }

    @Test public void repeatedSelectorsShareOneObservationButKeepRuleOrderAndPreviewEvidence() {
        var window = new WindowSelector(Kind.ACTIVITY, HOST, null, List.of());
        var preview = hide(window);
        var rules = new ArrayList<ElementRule>();
        for (int i = 0; i < 52; i++)
            rules.add(new ElementRule(id(), PKG, preview.selector(), new Modify(i, null, null, null, null, null)));
        var unreadable = new Node(0, 1, "Button", null, "", "", null, false);
        for (int order = 0; order < 2; order++) {
            Collections.reverse(rules);
            var index = new RuleIndex(PKG, rules.stream().map(RuleCodec::encode).toList());
            for (var nodes : List.of(List.of(ROOT, BUTTON), List.of(ROOT, BUTTON, BUTTON),
                    List.of(ROOT, BUTTON, unreadable))) {
                var snapshot = new WindowSnapshot(PKG, Kind.ACTIVITY, HOST, "", nodes, true);
                var detail = index.evaluateDetailed(snapshot, preview);
                var matcher = new IndexedMatcher(snapshot);
                int[] calls = {0};
                assertEquals(detail.plan(), index.evaluate(snapshot, preview, null, rule -> {
                    calls[0]++;
                    return matcher.evaluate(rule);
                }, selector -> { throw new AssertionError("Expected full selector reuse"); }));
                assertEquals(1, calls[0]);
                assertEquals(52, detail.candidates());
                assertEquals(48, detail.matches().size());
                for (int i = 0; i < rules.size(); i++) {
                    var rule = rules.get(i);
                    if (i < 48) assertEquals(rule.id(), detail.matches().get(i).id());
                    var summary = ReferenceMatcher.evaluate(rule, snapshot).summary();
                    assertEquals(summary.targets(), detail.plan().targets().getOrDefault(rule.id(), List.of()));
                    assertEquals(summary.incomplete(), detail.plan().incomplete().contains(rule.id()));
                    if (!summary.targets().isEmpty()) assertEquals(rule.operation(), detail.plan().operations().get(rule.id()));
                }
                var evidence = ReferenceMatcher.evaluate(preview, snapshot).summary();
                assertEquals(evidence.targets(), detail.plan().previewTargets());
                assertEquals(evidence.evidenceCount(), detail.plan().previewEvidenceCount());
                assertEquals(evidence.ambiguousGroups(), detail.plan().previewAmbiguousGroups());
            }
        }
    }

    private static void checkAgainstReference(RuleIndex index, List<? extends Rule> rules, WindowSnapshot snapshot,
                                              ElementRule preview, int windows, int elements) {
        var matcher = new IndexedMatcher(snapshot);
        var matches = new ArrayList<RuleIndex.Match>();
        int[] calls = {0, 0};
        var plan = index.evaluate(snapshot, preview, matches, rule -> {
            var result = matcher.evaluate(rule);
            calls[0]++;
            if (result.window() == ReferenceMatcher.Status.MATCHED && rule instanceof ElementRule) calls[1]++;
            return result;
        }, selector -> {
            calls[1]++;
            return matcher.matchElement(selector);
        });
        assertArrayEquals(new int[]{windows, elements}, calls);
        assertEquals(new RuleIndex.Detail(plan, rules.size(), matches), index.evaluateDetailed(snapshot, preview));
        assertEquals(Math.min(48, rules.size()), matches.size());
        boolean close = false;
        for (int i = 0; i < rules.size(); i++) {
            var rule = rules.get(i);
            var result = ReferenceMatcher.evaluate(rule, snapshot);
            if (i < matches.size()) {
                assertEquals(rule.id(), matches.get(i).id());
                assertEquals(result.window(), matches.get(i).window());
                assertEquals(result.summary().evidenceCount(), matches.get(i).candidates());
            }
            if (rule instanceof ElementRule element) {
                var summary = result.summary();
                assertEquals(summary.targets(), plan.targets().getOrDefault(rule.id(), List.of()));
                assertEquals(summary.targets().isEmpty() ? null : element.operation(), plan.operations().get(rule.id()));
                assertEquals(summary.incomplete() && element.item() == null, plan.incomplete().contains(rule.id()));
            } else close |= result.window() == ReferenceMatcher.Status.MATCHED;
        }
        assertEquals(close, plan.closeMatched());
        if (preview != null) {
            var summary = ReferenceMatcher.evaluate(preview, snapshot).summary();
            assertEquals(summary.incomplete() ? List.of() : summary.targets(), plan.previewTargets());
            assertEquals(summary.evidenceCount(), plan.previewEvidenceCount());
            assertEquals(summary.ambiguousGroups(), plan.previewAmbiguousGroups());
        }
    }

    @Test public void hundredDifferentTargetsShareOnlyTheirCurrentWindowObservation() {
        var window = new WindowSelector(Kind.ACTIVITY, HOST, null, List.of(new ElementConditions(LEFT, null)));
        var rules = new ArrayList<ElementRule>();
        var nodes = new ArrayList<>(List.of(ROOT, BUTTON));
        for (int i = 0; i < 100; i++) {
            var target = new ElementSelector("Label", PKG + ":id/tag" + i, null, null, null, null);
            rules.add(new ElementRule(id(), PKG, window, null, target, Target.ELEMENT));
            nodes.add(new Node(0, i + 1, "Label", target.resource(), "", "", null, false));
        }
        var index = new RuleIndex(PKG, rules.stream().map(RuleCodec::encode).toList());
        var matched = new WindowSnapshot(PKG, Kind.ACTIVITY, HOST, "", nodes, true);
        var partial = new WindowSnapshot(PKG, Kind.ACTIVITY, HOST, "", nodes, false);
        nodes.remove(1);
        var missing = new WindowSnapshot(PKG, Kind.ACTIVITY, HOST, "", nodes, true);
        checkAgainstReference(index, rules, matched, rules.get(99), 1, 100);
        checkAgainstReference(index, rules, missing, rules.get(99), 1, 0);
        checkAgainstReference(index, rules, partial, rules.get(99), 1, 0);
        checkAgainstReference(index, rules, matched, hide(window), 2, 101); // New preview, independent check.
    }

    @Test public void interleavedWindowsRespectOwnerAndDistinctFeatureSets() {
        var a = new WindowSelector(Kind.DIALOG, HOST, "Panel", List.of(new ElementConditions(LEFT, null)));
        var b = new WindowSelector(Kind.DIALOG, HOST, "Panel", List.of(headingCondition(), new ElementConditions(LEFT, null)));
        var other = new WindowSelector(Kind.DIALOG, HOST, "Other", List.of(new ElementConditions(LEFT, null)));
        var right = new ElementSelector("Button", PKG + ":id/right", null, null, null, null);
        var c = new WindowSelector(Kind.DIALOG, HOST, "Panel", List.of(new ElementConditions(right, null)));
        var second = new ElementRule(id(), PKG, a, null, right, Target.ELEMENT);
        var rules = new ArrayList<Rule>(List.of(hide(a), hide(b), new WindowRule(id(), PKG, b), second,
                hide(other), hide(c), new ElementRule(id(), PKG, second.selector(), new Remove(true)),
                new ElementRule(id(), PKG, b, null, right, Target.ELEMENT)));
        for (int order = 0; order < 2; order++) {
            var index = new RuleIndex(PKG, rules.stream().map(RuleCodec::encode).toList());
            checkAgainstReference(index, rules, panel(Kind.DIALOG, UPDATE.value()), second, 5, 4);
            checkAgainstReference(index, rules, panel(Kind.DIALOG, null), second, 5, 2);
            checkAgainstReference(index, rules, panel(Kind.DIALOG, "加载中"), second, 5, 2);
            Collections.reverse(rules);
        }
    }

    @Test public void cardAndElementStayDistinctAcrossInterleavedGroupsAndIncompleteRows() {
        var window = new WindowSelector(Kind.ACTIVITY, HOST, null, List.of());
        var list = new ElementSelector("List", PKG + ":id/feed", null, null, null, null);
        var item = new ItemScope(list, "Card", 2);
        var card = new ElementRule(id(), PKG, window, item, LEFT, Target.ITEM_ROOT);
        var child = new ElementRule(id(), PKG, window, item, LEFT, Target.ELEMENT);
        var resize = new ElementRule(id(), PKG, card.selector(), new Modify(35, null, null, null, null, null));
        var snapshot = new WindowSnapshot(PKG, Kind.ACTIVITY, HOST, "", List.of(ROOT,
                new Node(0, 0, "List", list.resource(), "", "", null, false),
                new Node(1, 0, "Card", "", "", "", 2, true),
                new Node(2, 0, "Button", LEFT.resource(), "", "", null, false),
                new Node(1, 1, "Card", "", "", "", 2, true),
                new Node(4, 0, "Button", null, "", "", null, false)), true);
        var index = new RuleIndex(PKG, List.of(RuleCodec.encode(card), RuleCodec.encode(child), RuleCodec.encode(resize)));
        checkAgainstReference(index, List.of(card, child, resize), snapshot, card, 1, 2);
        var plan = index.evaluate(snapshot, card);
        assertEquals(Map.of(card.id(), List.of(2), resize.id(), List.of(2), child.id(), List.of(3)), plan.targets());
        assertTrue(plan.incomplete().isEmpty());
        assertTrue(plan.previewTargets().isEmpty());
        assertEquals(1, plan.previewEvidenceCount());
    }

    @Test public void coldStartProtectsCollapsedRowsWithoutChangingUniqueMatching() {
        WindowSelector window = new WindowSelector(Kind.ACTIVITY, HOST, null, List.of());
        ElementRule collapse = hide(window);
        RuleIndex unique = new RuleIndex(PKG, List.of(RuleCodec.encode(collapse)));
        assertTrue(unique.requiresBindingObservation());
        assertFalse(unique.hasItems());
        assertTrue(unique.hasCollapseRules());
        assertEquals(List.of(LEFT), unique.collapseAnchors(Kind.ACTIVITY, HOST));
        assertTrue(unique.collapseAnchors(Kind.DIALOG, HOST).isEmpty());
        assertTrue(unique.collapseAnchors(Kind.ACTIVITY, HOST + "2").isEmpty());
        assertEquals(List.of(1), unique.evaluate(panel(Kind.ACTIVITY, ""), null).targets().get(collapse.id()));

        ElementRule keep = new ElementRule(id(), PKG, collapse.selector(), new Remove(true));
        ElementRule modify = new ElementRule(id(), PKG, collapse.selector(),
                new Modify(null, null, 0.5f, null, null, null));
        RuleIndex other = new RuleIndex(PKG, List.of(RuleCodec.encode(keep), RuleCodec.encode(modify)));
        assertFalse(other.hasEarlyCandidates());
        assertTrue(other.requiresBindingObservation());
        var keepOnly = new RuleIndex(PKG, List.of(RuleCodec.encode(keep)));
        assertTrue(keepOnly.requiresBindingObservation());
        assertFalse(keepOnly.hasEarlyCandidates());
        assertFalse(keepOnly.hasItems());
        assertFalse(new RuleIndex(PKG, List.of(RuleCodec.encode(modify))).requiresBindingObservation());
        assertEquals(Map.of(keep.id(), List.of(1), modify.id(), List.of(1)),
                other.evaluate(panel(Kind.ACTIVITY, ""), null).targets());
        assertFalse(new RuleIndex(PKG, List.of()).requiresBindingObservation());

        ItemScope item = new ItemScope(new ElementSelector("List", PKG + ":id/feed",
                null, null, null, null), "Card", 2);
        ElementRule feed = new ElementRule(id(), PKG,
                new ElementTargetSelector(window, item, new ElementConditions(LEFT, null), Target.ITEM_ROOT), new Remove(true));
        RuleIndex cards = new RuleIndex(PKG, List.of(RuleCodec.encode(feed)));
        assertTrue(cards.hasItems());
        assertFalse(cards.hasCollapseRules());
        var root = new RuleIndex(PKG, List.of(RuleCodec.encode(feed.withOperation(new Remove(false)))));
        assertEquals(List.of(LEFT), root.collapseAnchors(Kind.ACTIVITY, HOST));
        assertTrue(cards.requiresBindingObservation());
    }

    @Test public void layoutAnchorsTriggerObservationOncePerFilterAndOnlyInTheirScope() {
        var window = new WindowSelector(Kind.ACTIVITY, HOST, null, List.of());
        var rule = hide(window);
        var rows = new ArrayList<String>();
        for (var operation : List.of(new Modify(0, null, null, null, null, null),
                new Modify(null, 0, null, null, null, null),
                new Modify(null, null, null, 12f, null, null),
                new Modify(null, null, null, null, "", null))) {
            assertTrue(RuleIndex.layoutChange(operation));
            var encoded = RuleCodec.encode(new ElementRule(id(), PKG, rule.selector(), operation));
            rows.add(encoded);
            var index = new RuleIndex(PKG, List.of(encoded));
            assertFalse(index.hasItems());
            assertFalse(index.hasCollapseRules());
            assertTrue(index.hasEarlyCandidates());
            assertTrue(index.requiresBindingObservation());
        }
        rows.add(RuleCodec.encode(rule));
        var mixed = new RuleIndex(PKG, rows);
        assertEquals(List.of(LEFT), mixed.collapseAnchors(Kind.ACTIVITY, HOST));
        assertEquals(List.of(LEFT), mixed.layoutAnchors(Kind.ACTIVITY, HOST));
        assertTrue(mixed.layoutAnchors(Kind.DIALOG, HOST).isEmpty());
        assertTrue(mixed.layoutAnchors(Kind.ACTIVITY, HOST + "2").isEmpty());
        var weak = new ElementSelector(null, null, UPDATE, null, null, null);
        var weakRule = new ElementRule(id(), PKG, window, null, weak, Target.ELEMENT)
                .withOperation(new Modify(24, null, null, null, null, null));
        var formal = new RuleIndex(PKG, List.of(RuleCodec.encode(weakRule)));
        assertFalse(formal.hasEarlyCandidates());
        assertTrue(formal.watches(Kind.ACTIVITY, HOST));
    }

    @Test public void detailPreservesPlanAndSeparatesWindowFromElementEvidence() {
        ElementRule rule = hide(new WindowSelector(Kind.DIALOG, HOST, "Panel", List.of(headingCondition(), new ElementConditions(LEFT, null))));
        RuleIndex index = new RuleIndex(PKG, List.of(RuleCodec.encode(rule)));
        WindowSnapshot duplicate = new WindowSnapshot(PKG, Kind.DIALOG, HOST, "Panel",
                List.of(ROOT, BUTTON, BUTTON, heading(UPDATE.value())), true);
        var detail = index.evaluateDetailed(duplicate, null);
        assertEquals(index.evaluate(duplicate, null), detail.plan());
        var match = detail.matches().get(0);
        assertEquals(rule.id(), match.id());
        assertEquals("MATCHED", match.window().name());
        assertEquals("AMBIGUOUS", match.element().name());
        assertEquals(2, match.candidates());
        var pending = index.evaluateDetailed(panel(Kind.DIALOG, null), null).matches().get(0);
        assertEquals("INCOMPLETE", pending.window().name());
        assertNull(pending.element());
    }

    private static ElementRule hide(WindowSelector window) {
        return new ElementRule(id(), PKG, window, null, LEFT, Target.ELEMENT);
    }

    @Test public void closeOnlyWhenBothFeaturesAndWindowMatch() {
        for (Kind kind : List.of(Kind.DIALOG, Kind.POPUP)) {
            WindowSelector update = new WindowSelector(kind, HOST, "Panel", List.of(headingCondition(), new ElementConditions(LEFT, null)));
            String row = RuleCodec.encode(new WindowRule(id(), PKG, update));
            RuleIndex index = new RuleIndex(PKG, List.of(row));
            assertTrue(index.watches(kind, HOST));
            assertFalse(index.watches(kind, HOST + "Other"));
            assertFalse(index.evaluate(panel(kind, "确认删除"), null).closeMatched());
            assertFalse(index.evaluate(panel(kind, "正在载入…"), null).closeMatched());
            assertFalse(index.evaluate(panel(Kind.ACTIVITY, UPDATE.value()), null).closeMatched());
            assertTrue(index.evaluate(panel(kind, UPDATE.value()), null).closeMatched());
            assertThrows(IllegalArgumentException.class, () -> new RuleIndex("example.other", List.of(row)));
        }
    }

    @Test public void delayedDismissalMustConfirmAtLeastOneOriginalRule() {
        var button = new ElementConditions(LEFT, null);
        var first = new WindowRule(id(), PKG, new WindowSelector(Kind.DIALOG, HOST, "Panel",
                List.of(headingCondition(), button)));
        var other = new ElementSelector("Heading", null, new TextCondition(Mode.EXACT, "OK"), null, null, null);
        var second = new WindowRule(id(), PKG, new WindowSelector(Kind.DIALOG, HOST, "Panel",
                List.of(new ElementConditions(other, null), button)));
        var index = new RuleIndex(PKG, List.of(RuleCodec.encode(first), RuleCodec.encode(second)));
        var before = index.evaluate(panel(Kind.DIALOG, UPDATE.value()), null);
        var after = index.evaluate(panel(Kind.DIALOG, "OK"), null);
        assertTrue(before.closeMatched() && after.closeMatched());
        assertFalse(after.confirms(before.closeRuleIds()));
        assertTrue(after.confirms(Set.of(first.id(), second.id())));
    }

    @Test public void overlappingSelectorsKeepFallbackAndPreviewContributions() {
        WindowSelector update = new WindowSelector(Kind.POPUP, HOST, "Panel", List.of(headingCondition(), new ElementConditions(LEFT, null)));
        ElementRule a = hide(update);
        ElementRule b = hide(new WindowSelector(Kind.POPUP, HOST, "Panel", List.of()));
        RuleIndex index = new RuleIndex(PKG, List.of(RuleCodec.encode(a), RuleCodec.encode(b),
                RuleCodec.encode(new WindowRule(id(), PKG, update))));
        RuleIndex.Plan both = index.evaluate(panel(Kind.POPUP, UPDATE.value()), b);
        assertTrue(both.closeMatched());
        assertEquals(Map.of(a.id(), List.of(1), b.id(), List.of(1)), both.targets());
        assertEquals(Map.of(a.id(), a.operation(), b.id(), b.operation()), both.operations());
        assertEquals(List.of(1), both.previewTargets());
        RuleIndex.Plan changed = index.evaluate(panel(Kind.POPUP, ""), null);
        assertFalse(changed.closeMatched());
        assertEquals(Map.of(b.id(), List.of(1)), changed.targets());
        assertTrue(changed.previewTargets().isEmpty());
        RuleIndex.Plan partial = index.evaluate(new WindowSnapshot(PKG, Kind.POPUP, HOST, "Panel", List.of(ROOT, BUTTON), false), a);
        assertFalse(partial.closeMatched());
        assertTrue(partial.targets().isEmpty());
        assertEquals(Set.of(a.id(), b.id()), partial.incomplete());
        assertTrue(partial.previewTargets().isEmpty());
    }

    @Test public void ambiguousOrIncompleteRulesNeverProduceNewEffects() {
        ElementRule rule = hide(new WindowSelector(Kind.ACTIVITY, HOST, null, List.of()));
        RuleIndex index = new RuleIndex(PKG, List.of(RuleCodec.encode(rule)));
        Node duplicate = new Node(0, 1, "Button", LEFT.resource(), "其他", "", null, false);
        RuleIndex.Plan result = index.evaluate(new WindowSnapshot(PKG, Kind.ACTIVITY, HOST, "",
                List.of(ROOT, BUTTON, duplicate), true), rule);
        assertTrue(result.targets().isEmpty());
        assertTrue(result.previewTargets().isEmpty());
        assertTrue(result.incomplete().isEmpty());
    }

    @Test public void ambiguityAndWindowEvidenceAreIndependentOfRuleOrderAndRequireCompleteObservation() {
        WindowSelector scope = new WindowSelector(Kind.ACTIVITY, HOST, null, List.of());
        ElementSelector marker = new ElementSelector("Label", PKG + ":id/source", null, null, null, null);
        WindowSelector narrowed = new WindowSelector(Kind.ACTIVITY, HOST, null, List.of(new ElementConditions(marker, null)));
        ElementRule ambiguous = new ElementRule(id(), PKG, narrowed, null, LEFT, Target.ELEMENT);
        ElementRule evidence = new ElementRule(id(), PKG, scope, null, marker, Target.ELEMENT);
        List<Node> nodes = List.of(ROOT, BUTTON,
                new Node(0, 1, "Button", LEFT.resource(), "other", "", null, false),
                new Node(0, 2, "Label", marker.resource(), "source", "", null, false));
        String first = RuleCodec.encode(ambiguous), second = RuleCodec.encode(evidence);
        RuleIndex index = new RuleIndex(PKG, List.of(first, second));
        WindowSnapshot snapshot = new WindowSnapshot(PKG, Kind.ACTIVITY, HOST, "", nodes, true);
        RuleIndex.Plan plan = index.evaluate(snapshot, ambiguous);
        assertEquals(Map.of(evidence.id(), List.of(3)), plan.targets());
        assertTrue(plan.previewTargets().isEmpty());
        assertEquals(1, plan.previewAmbiguousGroups());
        assertEquals(plan, new RuleIndex(PKG, List.of(second, first)).evaluate(snapshot, ambiguous));
        assertTrue(index.evaluate(panel(Kind.ACTIVITY, ""), ambiguous).targets().isEmpty());
        RuleIndex.Plan partial = index.evaluate(new WindowSnapshot(PKG, Kind.ACTIVITY, HOST,
                "", nodes, false), ambiguous);
        assertEquals(Set.of(ambiguous.id(), evidence.id()), partial.incomplete());
        assertTrue(partial.targets().isEmpty());
        assertTrue(partial.previewTargets().isEmpty());
    }

    @Test public void failedWriteNeverAcquiresRestorationRightsOrInterruptsOtherTargets() {
        class Item { boolean hidden; boolean refuse; boolean throwsError; }
        VisibilityLedger<Item> ledger = new VisibilityLedger<>(new VisibilityLedger.Access<>() {
            @Override public boolean visible(Item v) { return !v.hidden; }
            @Override public boolean hidden(Item v) { return v.hidden; }
            @Override public void setHidden(Item v, boolean hidden) {
                if (v.throwsError) throw new IllegalStateException();
                if (!v.refuse) v.hidden = hidden;
            }
        });
        Item refused = new Item(), failed = new Item(), good = new Item();
        refused.refuse = true;
        failed.throwsError = true;
        ledger.reconcile(Set.of(refused, failed, good));
        assertTrue(ledger.owns(good));
        refused.refuse = failed.throwsError = false;
        refused.hidden = failed.hidden = true;
        assertFalse(ledger.owns(refused));
        assertFalse(ledger.owns(failed));
        ledger.dispose();
        assertTrue(refused.hidden && failed.hidden);
        assertFalse(good.hidden);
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
