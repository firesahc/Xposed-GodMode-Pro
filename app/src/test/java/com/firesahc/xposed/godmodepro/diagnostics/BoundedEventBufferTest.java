package com.firesahc.xposed.godmodepro.diagnostics;

import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticCodes;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticEvent;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticLevel;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticRole;
import com.firesahc.xposed.godmodepro.diagnostics.core.BoundedEventBuffer;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class BoundedEventBufferTest {
    @Test public void severeEventCanEvictOlderLowPriorityEventButCapacityStaysBounded() {
        BoundedEventBuffer buffer = new BoundedEventBuffer(1, 4096);
        assertEquals(BoundedEventBuffer.OfferResult.ACCEPTED, buffer.offer(event(DiagnosticCodes.Code.MATCH_WINDOW, DiagnosticLevel.DEBUG)));
        assertEquals(BoundedEventBuffer.OfferResult.EVICTED_LOWER_PRIORITY,
                buffer.offer(event(DiagnosticCodes.Code.LINK_LOST, DiagnosticLevel.WARN)));
        assertEquals(1, buffer.size());
        assertEquals(DiagnosticCodes.Code.LINK_LOST, buffer.drain(1).get(0).code());
    }

    @Test public void lowPriorityEventIsDroppedWhenOnlyMoreSevereEventRemains() {
        BoundedEventBuffer buffer = new BoundedEventBuffer(1, 4096);
        buffer.offer(event(DiagnosticCodes.Code.LINK_LOST, DiagnosticLevel.WARN));
        assertEquals(BoundedEventBuffer.OfferResult.DROPPED_INCOMING,
                buffer.offer(event(DiagnosticCodes.Code.MATCH_WINDOW, DiagnosticLevel.DEBUG)));
    }

    @Test public void doesNotStopAtSevereHeadWhenThereIsAnEvictableRecord() {
        var buffer = new BoundedEventBuffer(2, 4096);
        buffer.offer(event(DiagnosticCodes.Code.LINK_LOST, DiagnosticLevel.ERROR));
        buffer.offer(event(DiagnosticCodes.Code.MATCH_WINDOW, DiagnosticLevel.DEBUG));
        assertEquals(BoundedEventBuffer.OfferResult.EVICTED_LOWER_PRIORITY,
                buffer.offer(event(DiagnosticCodes.Code.LINK_LOST, DiagnosticLevel.WARN)));
        assertEquals(DiagnosticLevel.ERROR, buffer.drain(1).get(0).level());
    }

    private static DiagnosticEvent event(DiagnosticCodes.Code code, DiagnosticLevel level) {
        return DiagnosticEvent.builder(code, level, DiagnosticRole.TARGET, "target").build();
    }
}
