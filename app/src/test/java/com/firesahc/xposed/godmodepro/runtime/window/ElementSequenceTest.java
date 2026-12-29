package com.firesahc.xposed.godmodepro.runtime.window;

import com.firesahc.xposed.godmodepro.runtime.observation.WindowSnapshot.Node;

import org.junit.Test;

import static org.junit.Assert.*;

public class ElementSequenceTest {
    private static final Object PARENT = new Object();
    private static final Object FIRST = new String("same");
    private static final Object SECOND = new String("same");

    private static Node node(int index, String text) {
        return new Node(0, index, "Label", "", text, "", null, false);
    }

    private static ElementSequence<Object> sequence(long revision, Object... views) {
        var sequence = new ElementSequence<>(revision, "");
        for (int i = 0; i < views.length; i++) sequence.add(views[i], PARENT, node(i, "old"), false);
        return sequence;
    }

    @Test public void boundariesClampAndPositionUsesIdentity() {
        var empty = sequence(0);
        assertEquals(-1, empty.step(-1, 1));
        var entries = sequence(0, FIRST, SECOND);
        assertEquals(0, entries.step(-1, 1));
        assertEquals(0, entries.step(0, -1));
        assertEquals(1, entries.step(0, 1));
        assertEquals(1, entries.step(1, 1));
        assertEquals(1, entries.position(SECOND));
        assertEquals(-1, entries.position(new String("same")));
        assertNull(entries.at(-1));
        assertNull(entries.at(2));
    }

    @Test public void incompleteIsNotAnEmptySuccessfulObservation() {
        var complete = sequence(0);
        var partial = ElementSequence.incomplete(0);
        assertTrue(complete.complete());
        assertFalse(partial.complete());
        partial.inheritVersion(complete, -1);
        assertNotEquals(complete.version(), partial.version());
    }

    @Test public void staleGestureCannotLandOnReplacementReorderOrReboundHolder() {
        var initial = sequence(3, FIRST, SECOND);
        for (var refreshed : java.util.List.of(sequence(3, FIRST), sequence(3, FIRST, new String("same")),
                sequence(3, SECOND, FIRST), sequence(4, FIRST, SECOND))) {
            refreshed.inheritVersion(initial, -1);
            assertNotEquals(initial.version(), refreshed.version());
        }
        var shifted = new ElementSequence<>(3, "");
        shifted.add(FIRST, PARENT, node(2, "old"), false);
        shifted.add(SECOND, PARENT, node(3, "old"), false);
        shifted.inheritVersion(initial, -1);
        assertNotEquals(initial.version(), shifted.version());
    }

    @Test public void refreshedTextKeepsCoordinatesButEvidenceMustBeRechecked() {
        var original = sequence(0, FIRST);
        var current = new ElementSequence<>(0, "");
        current.add(FIRST, PARENT, node(0, "new"), false);
        current.inheritVersion(original, 0);
        assertNotEquals(original.version(), current.version());
        current.inheritVersion(original, -1);
        assertEquals(original.version(), current.version());
        assertNotEquals(original.at(0).marker(), current.at(0).marker());
        current.add(SECOND, PARENT, node(1, null), false);
        assertNull(current.at(1).marker());
    }

    @Test public void inheritedSliderVersionDoesNotReuseOldFeedHints() {
        var initial = sequence(0, FIRST, SECOND);
        var available = new ElementSequence<>(0, "");
        available.add(FIRST, PARENT, node(0, "old"), true);
        available.add(SECOND, PARENT, node(1, "old"), false);
        available.inheritVersion(initial, -1);
        assertEquals(initial.version(), available.version());
        assertTrue(available.at(0).feedAvailable());
        assertFalse(available.at(1).feedAvailable());

        var unavailable = sequence(0, FIRST, SECOND);
        unavailable.inheritVersion(available, -1);
        assertEquals(initial.version(), unavailable.version());
        assertFalse(unavailable.at(0).feedAvailable());
    }
}
