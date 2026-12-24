package com.firesahc.xposed.godmodepro.runtime.window;

import com.firesahc.xposed.godmodepro.runtime.execution.RuleIndex;
import com.firesahc.xposed.godmodepro.runtime.matching.ReferenceMatcher.Status;
import org.junit.Test;

import static org.junit.Assert.*;

public class WindowDiagnosticsTest {
    @Test public void candidateChurnIsQuietButStatusTransitionsAreImmediate() {
        var last = new WindowDiagnostics.Last();
        var first = new RuleIndex.Match("id", Status.MATCHED, RuleIndex.Reason.WINDOW_SELECTOR, Status.AMBIGUOUS, 2);
        var more = new RuleIndex.Match("id", Status.MATCHED, RuleIndex.Reason.WINDOW_SELECTOR, Status.AMBIGUOUS, 3);
        var hit = new RuleIndex.Match("id", Status.MATCHED, RuleIndex.Reason.WINDOW_SELECTOR, Status.MATCHED, 1);
        assertTrue(last.changed(first, 0));
        assertFalse(last.changed(more, 1));
        assertTrue(last.changed(more, 10_000_000_000L));
        assertTrue(last.changed(hit, 10_000_000_001L));
        assertFalse(last.changed(first, 10_000_000_002L));
    }
}
