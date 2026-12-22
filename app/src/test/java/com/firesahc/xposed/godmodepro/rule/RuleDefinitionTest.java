package com.firesahc.xposed.godmodepro.rule;

import com.firesahc.xposed.godmodepro.rule.RuleDefinition.Element;
import com.firesahc.xposed.godmodepro.rule.RuleDefinition.WindowSelector;

import org.junit.Test;

import java.util.Base64;
import java.util.UUID;

import static org.junit.Assert.*;

public class RuleDefinitionTest {
    private static final String UID = UUID.randomUUID().toString();
    private static final String PKG = "com.example.host";
    private static final WindowSelector ALERT = new WindowSelector(
            "DIALOG", PKG + "/.Home", "AlertDialog", "更新 🛰", "版本 | 1.2.3");
    private static final Element LABEL = new Element("Button", PKG + ":id/left", "点击");

    @Test public void windowAndElementRoundTripRemainDistinct() {
        RuleDefinition window = new RuleDefinition(UID, PKG, ALERT, null);
        RuleDefinition normal = new RuleDefinition(UID, PKG, ALERT, LABEL);
        assertTrue(RuleDefinition.decode(window.encode()).closesWindow());
        assertFalse(RuleDefinition.decode(normal.encode()).closesWindow());
        assertEquals(window, RuleDefinition.decode(window.encode()));
        assertEquals(normal, RuleDefinition.decode(normal.encode()));
        assertNotEquals(window.encode(), normal.encode());
    }

    @Test public void truncationUnknownSchemaAndTrailingBytesAreRejected() {
        String encoded = new RuleDefinition(UID, PKG, ALERT, null).encode();
        assertThrows(IllegalArgumentException.class, () -> RuleDefinition.decode(null));
        assertThrows(IllegalArgumentException.class, () -> RuleDefinition.decode("bad data!"));
        assertThrows(IllegalArgumentException.class, () -> RuleDefinition.decode(encoded + "AAAA"));
        assertThrows(IllegalArgumentException.class, () -> RuleDefinition.decode(encoded.substring(0, 30)));
        byte[] bytes = Base64.getUrlDecoder().decode(encoded);
        bytes[0] = 42;
        String invalid = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        assertThrows(IllegalArgumentException.class, () -> RuleDefinition.decode(invalid));
    }

    @Test public void cannotCaptureActivityAsWholeOrWithoutIdentity() {
        WindowSelector page = new WindowSelector("ACTIVITY", PKG + "/.Main", "Activity", "", "");
        assertThrows(IllegalArgumentException.class, () -> new RuleDefinition(UID, PKG, page, null));
        assertThrows(IllegalArgumentException.class, () -> new RuleDefinition(UID, "other", ALERT, LABEL));
        assertThrows(IllegalArgumentException.class, () -> new Element("Button", "", " "));
        assertThrows(IllegalArgumentException.class,
                () -> new WindowSelector("UNKNOWN", PKG + "/.Main", "?", "标题", ""));
        assertThrows(IllegalArgumentException.class,
                () -> new WindowSelector("POPUP", PKG + "/.Main", "PopupWindow", "", ""));
    }
}
