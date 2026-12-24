package com.firesahc.xposed.godmodepro.diagnostics;

import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticCodes;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticEvent;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticLevel;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticRole;
import com.firesahc.xposed.godmodepro.diagnostics.core.EventAggregator;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class EventAggregatorTest {
    @Test public void repeatsAreSuppressedUntilQuietWindowThenSummarized() {
        EventAggregator aggregator = new EventAggregator(4, 100);
        DiagnosticEvent event = event("TITLE_PENDING");
        assertEquals(EventAggregator.Decision.EMIT, aggregator.record(event, 0).decision());
        assertEquals(EventAggregator.Decision.SUPPRESS, aggregator.record(event, 50).decision());
        EventAggregator.Result result = aggregator.record(event, 100);
        assertEquals(EventAggregator.Decision.EMIT, result.decision());
        assertEquals(Long.valueOf(2), result.event().count());
        assertEquals(Long.valueOf(100), result.event().lastNs());
    }

    @Test public void stateChangeEmitsImmediatelyAndKeyCountIsBounded() {
        EventAggregator aggregator = new EventAggregator(1, 1000);
        assertEquals(EventAggregator.Decision.EMIT, aggregator.record(event("A"), 0).decision());
        assertEquals(EventAggregator.Decision.EMIT, aggregator.record(event("B"), 1).decision());
        assertEquals(1, aggregator.size());
    }

    private static DiagnosticEvent event(String reason) {
        return DiagnosticEvent.builder(DiagnosticCodes.Code.MATCH_WINDOW, DiagnosticLevel.DEBUG,
                DiagnosticRole.TARGET, "target").reason(reason).outcome("INCOMPLETE").build();
    }
}
