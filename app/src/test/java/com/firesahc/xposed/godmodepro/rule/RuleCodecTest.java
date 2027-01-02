package com.firesahc.xposed.godmodepro.rule;

import com.firesahc.xposed.godmodepro.rule.Rule.*;

import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import static com.firesahc.xposed.godmodepro.rule.RuleCodec.*;
import static org.junit.Assert.*;

public class RuleCodecTest {
    private static final String PKG = "com.example";
    private static final String HOST = PKG + "/.Main";
    private static final ElementConditions VERSION = new ElementConditions(new ElementSelector(
            "TextView", null, new TextCondition(Mode.EXACT, " 版本更新 🛰 "), null, null, null), null);
    private static final ElementSelector LABEL = new ElementSelector("TextView", PKG + ":id/label",
            new TextCondition(Mode.CONTAINS, "广告"), new TextCondition(Mode.SUFFIX, "推广"),
            List.of(0, 65535), "FrameLayout");
    private static final WindowSelector DIALOG = new WindowSelector(Kind.DIALOG, HOST, "Dialog",
            List.of(VERSION, new ElementConditions(LABEL, null)));
    private static final ItemScope ITEM = new ItemScope(
            new ElementSelector(null, PKG + ":id/list", null, null, null, null), null, 0);
    private static final String PNG = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJ"
            + "AAAADUlEQVR4nGNgYGBgAAAABQABpfZFQAAAAABJRU5ErkJggg==";

    private static String id(int index) { return new UUID(0, index).toString(); }

    private static void rejects(Reason reason, Runnable operation) {
        assertEquals(reason, assertThrows(Failure.class, operation::run).reason());
    }

    @Test public void roundTripAllActionsScopesAndNullableViewType() {
        List<Rule> rules = List.of(new WindowRule(id(1), PKG, DIALOG),
                new ElementRule(id(2), PKG, new WindowSelector(Kind.ACTIVITY, HOST, null, List.of(new ElementConditions(LABEL, null))),
                        null, LABEL, Target.ELEMENT),
                new ElementRule(id(3), PKG, DIALOG, ITEM, LABEL, Target.ITEM_ROOT),
                new ElementRule(id(4), PKG, DIALOG, new ItemScope(ITEM.container(), null, null),
                        LABEL, Target.ITEM_ROOT));
        List<String> rows = new ArrayList<>();
        for (Rule rule : rules) rows.add(encode(rule));
        assertEquals(rules, decodeSnapshot(PKG, rows));
        assertEquals("版本更新 🛰", VERSION.self().text().value());
    }

    @Test public void schemaSixIsIsolatedEvenWithoutWindowEvidence() {
        // Produced by the pre-unification codec at f661d106.
        String row = "BgIAJDAwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwMQALY29tLmV4YW1wbGUACEFDVElW"
                + "SVRZABFjb20uZXhhbXBsZS8uTWFpbgAAAAAAAQADQm94AAAAAAABAQAFQmFkZ2UAAAABAAEAAAdFTEVNRU5UAA";
        rejects(Reason.UNSUPPORTED_VERSION, () -> ActiveRules.decode(row));
    }

    @Test public void bothLevelsRoundTripWithImageAndRejectOversize() {
        var box = new ElementSelector("Box", PKG + ":id/box", null, null, null, null);
        var marker = new ElementConditions(box, LABEL);
        var dialog = new WindowSelector(Kind.DIALOG, HOST, null, List.of(VERSION, marker));
        var close = new WindowRule(id(1), PKG, dialog);
        assertEquals(close, ActiveRules.decode(encode(close)));
        assertTrue(close.hasDescendantConditions());
        var image = new Modify(null, null, null, null, null, PNG);
        var locator = new ElementTargetSelector(dialog, null, new ElementConditions(box, LABEL), Target.ELEMENT);
        var rule = new ElementRule(id(2), PKG, locator, image);
        assertEquals(rule, ActiveRules.decode(encode(rule)));
        var huge = large(3, 0);
        var big = new ElementConditions(huge.conditions().self(), huge.conditions().self());
        var window = new WindowSelector(Kind.POPUP, HOST, null, List.of(big));
        var oversized = new ElementTargetSelector(window, huge.item(), big, Target.ELEMENT);
        rejects(Reason.RULE_TOO_LONG, () -> encode(new ElementRule(id(3), PKG, oversized, image)));
    }

    @Test public void swappingIndependentFeaturesPreservesBehaviorAndBytes() {
        var nested = new ElementConditions(VERSION.self(), LABEL);
        var first = new WindowSelector(Kind.DIALOG, HOST, "Panel", List.of(VERSION, nested));
        var second = new WindowSelector(Kind.DIALOG, HOST, "Panel", List.of(nested, VERSION));
        var a = new WindowRule(id(1), PKG, first);
        var b = new WindowRule(id(1), PKG, second);
        assertEquals(nested, first.features().get(1));
        assertTrue(a.hasDescendantConditions());
        assertEquals(encode(a), encode(b));
        assertEquals(a, ActiveRules.decode(encode(b)));
        var duplicate = new WindowRule(id(2), PKG, second);
        rejects(Reason.DUPLICATE_BEHAVIOR, () -> decodeSnapshot(PKG, List.of(encode(a), encode(duplicate))));
    }

    @Test public void scopedEvidenceSurvivesRoundTripAndChangesBehavior() {
        var window = new WindowSelector(Kind.ACTIVITY, HOST, null, List.of(new ElementConditions(LABEL, null)));
        var box = new ElementSelector("FrameLayout", null, null, null, null, null);
        var selector = new ElementTargetSelector(window, null, new ElementConditions(box, LABEL), Target.ELEMENT);
        var rule = new ElementRule(id(1), PKG, selector, new Remove(false));
        var other = new ElementRule(id(2), PKG, window, null, box, Target.ELEMENT);
        assertEquals(rule, ActiveRules.decode(encode(rule)));
        assertEquals(List.of(rule, other), decodeSnapshot(PKG, List.of(encode(rule), encode(other))));
        var scope = new ItemScope(new ElementSelector("List", PKG + ":id/list", null, null, null, null),
                "Card", 0);
        for (Target target : Target.values()) {
            var feed = new ElementRule(id(3), PKG,
                    new ElementTargetSelector(window, scope, rule.conditions(), target), new Remove(false));
            assertEquals(feed, ActiveRules.decode(encode(feed)));
            assertTrue(feed.hasDescendantConditions());
            assertThrows(IllegalArgumentException.class,
                    () -> ActiveRules.validate(new ElementTargetSelector(window, scope, new ElementConditions(box, null), target)));
            assertThrows(IllegalArgumentException.class,
                    () -> new ElementTargetSelector(window, scope, new ElementConditions(box, box), target));
        }
        assertThrows(IllegalArgumentException.class,
                () -> ActiveRules.validate(new ElementTargetSelector(window, ITEM, new ElementConditions(box, LABEL), Target.ELEMENT)));
        assertThrows(IllegalArgumentException.class,
                () -> new ElementTargetSelector(window, null, new ElementConditions(box, box), Target.ELEMENT));
        assertThrows(IllegalArgumentException.class,
                () -> new ElementTargetSelector(window, null, new ElementConditions(box, LABEL), Target.ITEM_ROOT));
    }

    @Test public void separateIdentityAndBehaviorIncludingScopeAndTarget() {
        String unique = encode(new ElementRule(id(1), PKG, DIALOG, null, LABEL, Target.ELEMENT));
        String feed = encode(new ElementRule(id(2), PKG, DIALOG, ITEM, LABEL, Target.ELEMENT));
        String root = encode(new ElementRule(id(3), PKG, DIALOG, ITEM, LABEL, Target.ITEM_ROOT));
        assertEquals(3, decodeSnapshot(PKG, List.of(unique, feed, root)).size());
        String same = encode(new ElementRule(id(4), PKG, DIALOG, ITEM, LABEL, Target.ITEM_ROOT));
        rejects(Reason.DUPLICATE_BEHAVIOR, () -> decodeSnapshot(PKG, List.of(root, same)));
        String other = encode(new WindowRule(id(1), PKG, DIALOG));
        rejects(Reason.DUPLICATE_ID, () -> decodeSnapshot(PKG, List.of(unique, other)));
        rejects(Reason.WRONG_PACKAGE, () -> decodeSnapshot("other", List.of(unique)));
    }

    @Test public void operationsShareSelectorButAffectBehaviorAndRoundTrip() {
        var collapse = new ElementRule(id(1), PKG, DIALOG, ITEM, LABEL, Target.ELEMENT);
        var reserve = new ElementRule(id(2), PKG, collapse.selector(), new Remove(true));
        var patch = new Modify(0, 8192, 0.25f, 14.5f, " 新标题 🛰 ", PNG);
        var modify = new ElementRule(id(3), PKG, collapse.selector(), patch);
        var clear = new ElementRule(id(4), PKG, collapse.selector(),
                new Modify(null, null, null, null, "", null));
        assertEquals(new Remove(false), collapse.operation());
        assertTrue(collapse.withOperation(patch).sameBehavior(modify));
        List<Rule> rules = List.of(collapse, reserve, modify, clear);
        assertEquals(rules, decodeSnapshot(PKG, rules.stream().map(RuleCodec::encode).toList()));
        rejects(Reason.DUPLICATE_BEHAVIOR, () -> decodeSnapshot(PKG,
                List.of(encode(collapse.withOperation(patch)), encode(modify))));
    }

    @Test public void modifyEncodesExactlySixFields() {
        var element = new ElementRule(id(1), PKG, DIALOG, ITEM, LABEL, Target.ELEMENT);
        var widthOnly = element.withOperation(new Modify(42, null, null, null, null, null));
        var decoder = Base64.getUrlDecoder();
        byte[] row = decoder.decode(encode(widthOnly));
        // The selector prefix is identical. Remove ends with one boolean.
        int start = decoder.decode(encode(element)).length - 1;
        assertArrayEquals(new byte[]{1, 0, 0, 0, 42, 0, 0, 0, 0, 0},
                Arrays.copyOfRange(row, start, row.length));
    }

    @Test public void rejectsMalformedImageHeadersTruncationAndUnboundedPayloads() {
        for (String value : List.of("", "!?", "A".repeat(4100), PNG.substring(0, 44),
                PNG.replace("AAAAEAAAAB", "AAAEAAAAAB"), PNG.replace("pfZF", "aaaa"))) {
            assertThrows(IllegalArgumentException.class,
                    () -> new Modify(null, null, null, null, null, value));
        }
    }

    @Test public void onlySuccessfulEmptyReadProducesEmptySnapshot() {
        assertEquals(List.of(), readSnapshot(PKG, List::of));
        rejects(Reason.READ_FAILED, () -> readSnapshot(PKG, () -> null));
        rejects(Reason.READ_FAILED, () -> readSnapshot(PKG, () -> { throw new IOException(); }));
        rejects(Reason.READ_FAILED, () -> readSnapshot(PKG, () -> { throw new IllegalStateException(); }));
        String valid = encode(new WindowRule(id(1), PKG, DIALOG));
        String old = Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[]{1, 0, 36});
        rejects(Reason.UNSUPPORTED_VERSION, () -> decodeSnapshot(PKG, List.of(valid, old)));
        rejects(Reason.MALFORMED, () -> decodeSnapshot(PKG, List.of(valid, "!!")));
    }

    @Test public void rejectUnknownSchemaActionEnumTruncationAndNonCanonicalInput() {
        String valid = encode(new WindowRule(id(1), PKG, DIALOG));
        rejects(Reason.MALFORMED, () -> decode(valid.substring(0, 10)));
        rejects(Reason.MALFORMED, () -> decode(valid + "AAAA"));
        rejects(Reason.MALFORMED, () -> decode(valid + "="));
        byte[] bytes = Base64.getUrlDecoder().decode(valid);
        Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
        assertEquals(8, bytes[0]);
        bytes[0] = 7;
        rejects(Reason.UNSUPPORTED_VERSION, () -> decode(encoder.encodeToString(bytes)));
        bytes[0] = 9;
        rejects(Reason.UNSUPPORTED_VERSION, () -> decode(encoder.encodeToString(bytes)));
        bytes[0] = SCHEMA;
        bytes[1] = 99;
        rejects(Reason.MALFORMED, () -> decode(encoder.encodeToString(bytes)));
        bytes[1] = 1;
        // Schema, action, three modified UTF length fields, then the UUID and package payloads.
        bytes[2 + 6 + id(1).length() + PKG.length()] = 'X';
        rejects(Reason.MALFORMED, () -> decode(encoder.encodeToString(bytes)));
    }

    // All fields here are ASCII. Vary the host length by exactly one byte per character.
    private static ElementRule large(int index, int extra) {
        String name = "x".repeat(512);
        TextCondition text = new TextCondition(Mode.EXACT, "z".repeat(256));
        ElementSelector selector = new ElementSelector(name, null, text, text, null, name);
        WindowSelector popup = new WindowSelector(Kind.POPUP, HOST + index + "a".repeat(extra),
                name, List.of(new ElementConditions(selector, null)));
        return new ElementRule(id(index), PKG, popup, new ItemScope(selector, name, null),
                selector, Target.ELEMENT);
    }

    private static ElementRule sized(int index, int rawBytes) {
        int base = Base64.getUrlDecoder().decode(encode(large(index, 0))).length;
        return large(index, rawBytes - base);
    }

    @Test public void singleRuleBoundaryBeforeAtAndBeyondLimit() {
        assertEquals(8191, encode(sized(1, 6143)).length());
        Rule rule = sized(1, 6144);
        String encoded = encode(rule);
        assertEquals(8192, encoded.length());
        assertEquals(rule, decode(encoded));
        rejects(Reason.RULE_TOO_LONG, () -> decode(encoded + "A"));
        // Base64url cannot produce length 8193. The next canonical length is 8194.
        rejects(Reason.RULE_TOO_LONG, () -> encode(sized(1, 6145)));
    }

    @Test public void snapshotBoundaryBeforeAtAndBeyondLimit() {
        List<String> rows = new ArrayList<>();
        for (int i = 1; i <= 8; i++) rows.add(encode(sized(i, 6000)));
        assertEquals(64000, rows.stream().mapToInt(String::length).sum());
        assertEquals(8, decodeSnapshot(PKG, rows).size());
        rows.set(0, encode(sized(1, 5999)));
        assertEquals(63999, rows.stream().mapToInt(String::length).sum());
        assertEquals(8, decodeSnapshot(PKG, rows).size());
        rows.set(1, encode(sized(2, 6001)));
        assertEquals(64001, rows.stream().mapToInt(String::length).sum());
        rejects(Reason.SNAPSHOT_TOO_LONG, () -> decodeSnapshot(PKG, rows));
    }
}
