package com.firesahc.xposed.godmodepro.ipc;

import org.junit.Test;

import java.util.UUID;

import static org.junit.Assert.assertThrows;

public class EditorPageTest {
    @Test public void windowPagesHaveNoElementCursor() {
        EditorPage.validateCursor("windows", 0, 0, -1, 0);
        EditorPage.validateCursor("windows", 1, 0, -1, 0);
        EditorPage.validateCursor("whole", 1, 0, -1, 0);
        reject("windows", -1, 0, -1, 0);
        reject("whole", 0, 0, -1, 0);
        reject("windows", 2, 1, -1, 0);
        reject("whole", 1, 0, 0, 1);
    }

    @Test public void navigationAllowsEmptySequencesAndBrowsingWithoutSelection() {
        for (String page : new String[]{"elements", "evidence"}) {
            EditorPage.validateCursor(page, 1, 1, -1, 0);
            EditorPage.validateCursor(page, 1, 1, 2, 3);
            reject(page, 0, 1, -1, 0);
            reject(page, 1, 0, 0, 1);
            reject(page, 1, 1, 1, 1);
            reject(page, 1, 1, -1, 1);
            reject(page, 1, 1, -2, 0);
            reject(page, 1, 1, 0, 0);
            reject(page, 1, 1, -1, -1);
        }
        EditorPage.validate("elements", false, null, null, null, 1, 2);
        EditorPage.validate("evidence", false, null, null, "WINDOW_DESCENDANT", 1, -1);
    }

    @Test public void editableEntriesNeedAnActualPosition() {
        String id = UUID.randomUUID().toString();
        EditorPage.validate("elements", true, id, "UNIQUE", null, 1, 0);
        EditorPage.validate("evidence", true, null, null, "ELEMENT_DESCENDANT", 1, 0);
        assertThrows(IllegalArgumentException.class,
                () -> EditorPage.validate("elements", true, id, "UNIQUE", null, 1, -1));
        assertThrows(IllegalArgumentException.class,
                () -> EditorPage.validate("evidence", true, null, null, "WINDOW_ELEMENT", 1, -1));
    }

    private static void reject(String page, long window, long version, int position, int total) {
        assertThrows(IllegalArgumentException.class,
                () -> EditorPage.validateCursor(page, window, version, position, total));
    }
}
