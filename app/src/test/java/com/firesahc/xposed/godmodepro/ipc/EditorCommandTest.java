package com.firesahc.xposed.godmodepro.ipc;

import org.junit.Test;
import java.util.UUID;
import static org.junit.Assert.*;

public class EditorCommandTest {
    private final String id = UUID.randomUUID().toString();

    @Test public void discoveryAndStorageRejectPreviousGeneration() {
        assertEquals(12, Discovery.VERSION);
        assertEquals(Discovery.APP + ".DISCOVER_V12", Discovery.ACTION);
        assertEquals(Discovery.APP + ".STORAGE_V12", Discovery.STORAGE_ACTION);
    }

    @Test public void windowSlotsAreExplicitAndBounded() {
        for (String action : new String[]{"beginEvidence", "clearEvidence"}) {
            for (int i = 0; i < 2; i++) {
                var command = EditorCommand.parse(action + ":" + i);
                assertEquals(i, command.position());
                assertEquals(action, command.action());
                assertFalse(command.allowedWithoutFocus());
            }
            for (String suffix : new String[]{"", ":", ":00", ":2", ":-1", ":1:0"})
                assertThrows(IllegalArgumentException.class, () -> EditorCommand.parse(action + suffix));
        }
        assertEquals(EditorNotice.UNKNOWN, EditorNotice.decode("APPLIED"));
        assertEquals(EditorNotice.NONE, EditorNotice.decode(null));
    }

    @Test public void rangePreviewRequiresAFeedRootTicketAndFocusEvenWithImage() {
        String ticket = UUID.randomUUID().toString();
        String plain = EditorCommand.selected("previewRange", id, "FEED_ROOT", ticket);
        assertEquals("previewRangeWithImage:" + id + ":FEED_ROOT:" + ticket, EditorCommand.withPreviewImage(plain));
        assertEquals("previewWithImage", EditorCommand.withPreviewImage("preview"));
        for (String wire : new String[]{plain, EditorCommand.withPreviewImage(plain)}) {
            var command = EditorCommand.parse(wire);
            assertTrue(command.rangePreview());
            assertTrue(command.matches(id, "FEED_ROOT"));
            assertFalse(command.matches(UUID.randomUUID().toString(), "FEED_ROOT"));
            assertFalse(command.matches(id, "FEED_ELEMENT"));
            assertEquals(ticket, command.value());
            assertFalse(command.allowedWithoutFocus());
            for (String bad : new String[]{wire.replace("FEED_ROOT", "UNIQUE"), wire.replace(id, "bad"),
                    wire.replace(ticket, ""), wire.replace(ticket, "invalid"), wire + ":extra",
                    wire.substring(0, wire.lastIndexOf(':'))})
                assertThrows(IllegalArgumentException.class, () -> EditorCommand.parse(bad));
        }
    }

    @Test public void selectedCommandsBindBothAnchorAndScope() {
        for (String name : new String[]{"condition", "scope:set", "op:set", "op:pick"}) {
            String value = switch (name) {
                case "condition" -> "text:EXACT:10:20";
                case "scope:set" -> "FEED_ROOT";
                case "op:set" -> "op:gone";
                default -> null;
            };
            var command = EditorCommand.parse(EditorCommand.selected(name, id, "UNIQUE", value));
            assertEquals(name, command.action());
            assertEquals(value, command.value());
            assertTrue(command.matches(id, "UNIQUE"));
            assertFalse(command.matches(id, "FEED_ROOT"));
            assertFalse(command.matches(UUID.randomUUID().toString(), "UNIQUE"));
            assertTrue(command.allowedWithoutFocus());
        }
    }

    @Test public void coordinatesAndFocusAreIndependent() {
        for (String name : new String[]{"seek", "finish", "confirmEvidence", "beginDescendant", "clearDescendant"}) {
            var command = EditorCommand.parse(EditorCommand.coordinate(name, 9, 3));
            assertEquals(9, command.version());
            assertEquals(3, command.position());
            assertFalse(command.allowedWithoutFocus());
        }
        assertEquals(-1, EditorCommand.parse("cancelEvidence:2:-1").position());
        assertEquals("text:CONTAINS:a:b", EditorCommand.parse("evidenceCondition:2:1:text:CONTAINS:a:b").value());
        for (String name : new String[]{"capture", "preview", "reset", "captureWithImage",
                "previewWithImage", "resumePick:" + id, "whole", "enterElements", "next", "back"})
            assertFalse(EditorCommand.parse(name).allowedWithoutFocus());
        assertTrue(EditorCommand.parse("status").allowedWithoutFocus());
        assertTrue(EditorCommand.parse("cancelPreview").allowedWithoutFocus());
    }

    @Test public void conditionKeepsColonsAndRequiresExplicitIgnore() {
        assertEquals("10:20", EditorCommand.Condition.parse("description:EXACT:10:20").text().value());
        assertNull(EditorCommand.Condition.parse("text:IGNORE:").text());
        for (String bad : new String[]{"text:IGNORE:unexpected", "text:IGNORE", "other:EXACT:x", "path:x"})
            assertThrows(IllegalArgumentException.class, () -> EditorCommand.Condition.parse(bad));
    }

    @Test public void onlyEditableElementsCarrySelectionIdentity() {
        EditorPage.validate("elements", true, id, "FEED_ROOT", null, 5, 1);
        EditorPage.validate("elements", false, null, null, null, 5, 1);
        EditorPage.validate("windows", false, null, null, null, 0, -1);
        EditorPage.validate("evidence", false, null, null, "WINDOW_ELEMENT", 2, -1);
        assertThrows(IllegalArgumentException.class,
                () -> EditorPage.validate("elements", true, id, null, null, 5, 1));
        assertThrows(IllegalArgumentException.class,
                () -> EditorPage.validate("evidence", true, null, null, null, 5, 1));
        assertThrows(IllegalArgumentException.class,
                () -> EditorPage.validate(null, false, null, null, null, 5, 1));
        assertThrows(IllegalArgumentException.class,
                () -> EditorPage.validate("whole", true, id, "UNIQUE", null, 5, 1));
    }

    @Test public void noLegacyCommandsOrPartialArguments() {
        for (String wire : new String[]{"condition:path", "condition:" + id + ":path", "op:pick:" + id,
                "op:set:" + id + ":op:gone", "scope:set:" + id + ":FEED_ROOT", "condition:x:UNIQUE:path",
                "scope:set:" + id + ":UNIQUE:INVALID", "op:set:" + id + ":UNIQUE:", "resumePick:1",
                "seek:a:0", "finish:2:-1", "cancelEvidence:2:-2", "seek:1:2147483648", "seek:1:2:3",
                "evidenceCondition:1:2", "status:x", "save", "undo", "unknown", null})
            assertThrows(IllegalArgumentException.class, () -> EditorCommand.parse(wire));
    }
}
