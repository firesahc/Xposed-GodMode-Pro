package com.firesahc.xposed.godmodepro.runtime.window;

import org.junit.Test;

import java.util.Set;

import static com.firesahc.xposed.godmodepro.runtime.window.EditSession.onlyAdded;
import static org.junit.Assert.*;

public class PreviewRecoveryTest {
    private static final Set<Integer> ROWS = Set.of(1, 2), ANCHORS = Set.of(11, 12);
    private static final Set<Integer> MORE = Set.of(1, 2, 3), MAPPED = Set.of(11, 12, 13);

    @Test public void requiresStrictGrowthOfBothOriginalSets() {
        assertTrue(onlyAdded(ROWS, ANCHORS, MORE, MAPPED, 1, 0));
        assertFalse(onlyAdded(ROWS, ANCHORS, ROWS, ANCHORS, 0, 0));
        assertFalse(onlyAdded(ROWS, ANCHORS, Set.of(2, 3, 4), MAPPED, 1, 0));
        assertFalse(onlyAdded(ROWS, ANCHORS, MORE, Set.of(11, 13, 14), 1, 0));
    }

    @Test public void rejectsMissingEvidenceAndChangedAmbiguity() {
        assertFalse(onlyAdded(ROWS, ANCHORS, MORE, ANCHORS, 1, 0));
        assertFalse(onlyAdded(ROWS, ANCHORS, MORE, MAPPED, 0, 0));
        assertFalse(onlyAdded(ROWS, ANCHORS, MORE, MAPPED, 2, 0));
        assertFalse(onlyAdded(ROWS, ANCHORS, MORE, MAPPED, 1, 1));
        assertFalse(onlyAdded(ROWS, ANCHORS, MORE, MAPPED, 1, -1));
    }
}
