package com.firesahc.xposed.godmodepro.runtime.window;

import com.firesahc.xposed.godmodepro.runtime.observation.WindowSnapshot.Node;

import com.firesahc.xposed.godmodepro.runtime.observation.WindowSnapshot;
import com.firesahc.xposed.godmodepro.rule.Rule;
import java.util.List;

import org.junit.Test;

import static org.junit.Assert.*;

public class ElementSequenceTest {
    private static final Object PARENT = new Object();
    private static final Object FIRST = new String("same");
    private static final Object SECOND = new String("same");

    private static Node node(int index, String text) {
        return new Node(0, index, "Label", "", text, "", null, false);
    }

    private static WindowSnapshot snapshot(Node... children) {
        var nodes = new java.util.ArrayList<Node>();
        nodes.add(new Node(-1, -1, "Root", "", "", "", null, false));
        nodes.addAll(List.of(children));
        return new WindowSnapshot("pkg", Rule.Kind.ACTIVITY, "pkg/.Main", "", "", "", nodes, true);
    }

    private static ElementSequence<Object> sequence(long revision, Object... views) {
        var nodes = new Node[views.length];
        for (int i = 0; i < views.length; i++) nodes[i] = node(i, "old");
        var sequence = new ElementSequence<>(revision, snapshot(nodes), 0);
        for (int i = 0; i < views.length; i++) sequence.add(views[i], PARENT, i + 1, false);
        return sequence;
    }

    @Test public void windowChildIsBoundToItsOriginalInstanceAndParent() {
        var child = new Node(1, 4, "Label", "", "badge", "", null, false);
        var entries = new ElementSequence<Object>(9, snapshot(node(2, "box"), child, node(3, "badge")), 0);
        entries.add(PARENT, null, 1, false);
        entries.add(FIRST, PARENT, 2, false);
        entries.add(SECOND, null, 3, false);
        var marker = new Rule.ElementSelector("Label", null,
                new Rule.TextCondition(Rule.Mode.EXACT, "badge"), null, null, null);
        assertTrue(entries.matchesChild(0, FIRST, marker));
        assertFalse(entries.matchesChild(0, SECOND, marker));
        assertFalse(entries.matchesChild(0, new String("same"), marker));
        assertFalse(entries.matchesChild(1, FIRST, marker));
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
        var shifted = new ElementSequence<>(3, snapshot(node(2, "old"), node(3, "old")), 0);
        shifted.add(FIRST, PARENT, 1, false);
        shifted.add(SECOND, PARENT, 2, false);
        shifted.inheritVersion(initial, -1);
        assertNotEquals(initial.version(), shifted.version());
    }

    @Test public void refreshedTextKeepsCoordinatesButEvidenceMustBeRechecked() {
        var original = sequence(0, FIRST);
        var current = new ElementSequence<>(0, snapshot(node(0, "new")), 0);
        current.add(FIRST, PARENT, 1, false);
        current.inheritVersion(original, 0);
        assertNotEquals(original.version(), current.version());
        current.inheritVersion(original, -1);
        assertEquals(original.version(), current.version());
        assertNotEquals(original.at(0).node(), current.at(0).node());
    }

    @Test public void filteredCoordinatesRetainOriginalPathAndParent() {
        var child = new Node(1, 4, "Label", "", "badge", "", null, false);
        var entries = new ElementSequence<>(9, snapshot(node(2, "box"), child), 1);
        entries.add(SECOND, FIRST, 2, false);
        var options = ElementSelectionOptions.unique(null).structure(true).structure(false);
        assertEquals(List.of(4), entries.condition(0, options).path());
        assertEquals("Label", entries.condition(0, options).parentClass());
        assertNull(entries.condition(1, options));
    }

    @Test public void unreadableCandidateChangesInvalidateEvidence() {
        var previous = new ElementSequence<>(9, snapshot(node(0, null)), 0);
        previous.add(FIRST, PARENT, 1, false);
        var current = new ElementSequence<>(9, snapshot(node(0, "")), 0);
        current.add(FIRST, PARENT, 1, false);
        current.inheritVersion(previous, 0);
        assertNotEquals(previous.version(), current.version());
    }

    @Test public void inheritedSliderVersionDoesNotReuseOldFeedHints() {
        var initial = sequence(0, FIRST, SECOND);
        var available = new ElementSequence<>(0, snapshot(node(0, "old"), node(1, "old")), 0);
        available.add(FIRST, PARENT, 1, true);
        available.add(SECOND, PARENT, 2, false);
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
