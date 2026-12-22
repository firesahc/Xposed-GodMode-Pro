package com.firesahc.xposed.godmodepro.runtime.observation;

import com.firesahc.xposed.godmodepro.rule.Rule.Kind;
import com.firesahc.xposed.godmodepro.runtime.observation.WindowSnapshot.Node;
import com.firesahc.xposed.godmodepro.runtime.observation.WindowSnapshot.Source;
import com.firesahc.xposed.godmodepro.runtime.observation.WindowSnapshot.State;

import org.junit.Test;

import java.util.List;

import static com.firesahc.xposed.godmodepro.runtime.observation.WindowSnapshot.MAX_NODES;
import static com.firesahc.xposed.godmodepro.runtime.observation.WindowSnapshot.State.*;
import static org.junit.Assert.*;

public class WindowSnapshotTest {
    private record Item(State state, String label, Item... children) {}

    private static class Tree implements Source<Item> {
        public State state(Item item) { return item.state; }
        public String viewClass(Item item) {
            assertTrue(item.state == VISIBLE || item.state == MODULE_HIDDEN);
            return "View";
        }
        public String resource(Item item) { return ""; }
        public String text(Item item) { return item.label; }
        public int childCount(Item item) { return item.children.length; }
        public Item childAt(Item item, int index) { return item.children[index]; }
    }

    private static <T> WindowSnapshot capture(T root, Source<T> source) {
        return WindowSnapshot.capture("example.app", Kind.DIALOG, "example.app/.Main", "Panel", root, source);
    }

    @Test public void filteringPreservesChildPositionsDuplicatesAndModuleOwnedSubtrees() {
        Item first = new Item(VISIBLE, " duplicate ");
        Item second = new Item(VISIBLE, "duplicate");
        Item root = new Item(VISIBLE, "", new Item(HOST_HIDDEN, "", first),
                new Item(OVERLAY, "", first), new Item(SENSITIVE, "secret"),
                new Item(DETACHED, ""), new Item(MODULE_HIDDEN, "", first), second);
        WindowSnapshot snapshot = capture(root, new Tree());
        assertTrue(snapshot.complete());
        assertNull(snapshot.title());
        assertNull(snapshot.detail());
        assertEquals(List.of(
                new Node(-1, -1, "View", "", "", null, null, false),
                new Node(0, 4, "View", "", "", null, null, false),
                new Node(1, 0, "View", "", "duplicate", null, null, false),
                new Node(0, 5, "View", "", "duplicate", null, null, false)
        ), snapshot.nodes());
        assertThrows(UnsupportedOperationException.class, () -> snapshot.nodes().clear());
    }

    @Test public void oversizeFieldsStayUnknownAndNeverFallBackToAnotherField() {
        String limit = "a".repeat(256);
        WindowSnapshot snapshot = capture(new Item(VISIBLE, "", new Item(VISIBLE, limit + "b")), new Tree() {
            @Override public String title() { return " Title "; }
            @Override public String detail() { return limit + "b"; }
            @Override public String description(Item item) { return limit; }
        });
        assertTrue(snapshot.complete());
        assertEquals("Title", snapshot.title());
        assertNull(snapshot.detail());
        assertNull(snapshot.nodes().get(1).text());
        assertEquals(limit, snapshot.nodes().get(1).description());
    }

    @Test public void completingAtBudgetDiffersFromHavingUnvisitedSiblings() {
        class Wide implements Source<Integer> {
            int count = MAX_NODES - 1;
            public State state(Integer value) { return VISIBLE; }
            public String viewClass(Integer value) { return "View"; }
            public int childCount(Integer value) { return value == 0 ? count : 0; }
            public Integer childAt(Integer value, int index) {
                assertTrue(index < MAX_NODES - 1);
                return index + 1;
            }
        }
        Wide source = new Wide();
        WindowSnapshot full = capture(0, source);
        assertEquals(MAX_NODES, full.nodes().size());
        assertTrue(full.complete());
        source.count++;
        WindowSnapshot partial = capture(0, source);
        assertEquals(full.nodes(), partial.nodes());
        assertFalse(partial.complete());
    }

    @Test public void filteredNodesConsumeBudgetAndDeepTraversalIsIterative() {
        Item leaf = new Item(VISIBLE, "");
        Item deep = leaf;
        for (int i = 1; i < MAX_NODES; i++) deep = new Item(VISIBLE, "", deep);
        assertTrue(capture(deep, new Tree()).complete());
        Item root = new Item(VISIBLE, "", new Item(OVERLAY, ""), deep);
        WindowSnapshot partial = capture(root, new Tree());
        assertFalse(partial.complete());
        assertEquals(MAX_NODES - 1, partial.nodes().size());
    }

    @Test public void invalidRootAndHostFailureAreIncomplete() {
        assertFalse(capture(new Item(DETACHED, ""), new Tree()).complete());
        WindowSnapshot partial = capture(new Item(VISIBLE, "", new Item(VISIBLE, "")), new Tree() {
            @Override public Item childAt(Item item, int index) { throw new IllegalStateException(); }
        });
        assertFalse(partial.complete());
        assertEquals(1, partial.nodes().size());
    }

    @Test public void rejectsSelfParentAndMissingRoot() {
        Node root = new Node(-1, -1, "View", "", "", "", null, false);
        Node bad = new Node(1, 0, "View", "", "", "", null, false);
        assertThrows(IllegalArgumentException.class, () -> new WindowSnapshot("example.app",
                Kind.DIALOG, null, null, null, null, List.of(root, bad), true));
        assertThrows(IllegalArgumentException.class, () -> new WindowSnapshot("example.app",
                Kind.DIALOG, null, null, null, null, List.of(), true));
    }
}
