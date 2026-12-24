package com.firesahc.xposed.godmodepro.diagnostics;

import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticCodes;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticEvent;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticLevel;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticRole;
import com.firesahc.xposed.godmodepro.diagnostics.core.EventJsonCodec;
import org.junit.Test;

import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class DiagnosticEventContractTest {
    @Test public void eventIsImmutableAndJsonIsStableAndEscaped() {
        DiagnosticEvent event = DiagnosticEvent.builder(
                        DiagnosticCodes.Code.MATCH_WINDOW, DiagnosticLevel.DEBUG,
                        DiagnosticRole.TARGET, "target-1")
                .sequence(7).wallTimeMs(10).elapsedNanos(20)
                .appRef("app\"1").reason("TITLE_PENDING").outcome("INCOMPLETE")
                .count(2L).frame("ReferenceMatcher#match").build();

        String json = EventJsonCodec.encode(event);
        assertTrue(json.startsWith("{\"schema\":1,\"event\":\"match.window\""));
        assertTrue(json.contains("app\\\"1"));
        assertTrue(json.contains("\"frames\":[\"ReferenceMatcher#match\"]"));
    }

    @Test public void rejectsUnknownCodeAndInvalidEventBounds() {
        try {
            DiagnosticCodes.fromWireName("unknown.event");
            fail();
        } catch (IllegalArgumentException expected) { }

        try {
            DiagnosticEvent.builder(DiagnosticCodes.Code.MATCH_WINDOW, DiagnosticLevel.DEBUG,
                    DiagnosticRole.TARGET, "target").sequence(-1).build();
            fail();
        } catch (IllegalArgumentException expected) { }

        DiagnosticEvent.Builder builder = DiagnosticEvent.builder(DiagnosticCodes.Code.MATCH_WINDOW,
                DiagnosticLevel.DEBUG, DiagnosticRole.TARGET, "target");
        for (int i = 0; i < DiagnosticEvent.MAX_FRAMES + 1; i++) builder.frame("frame");
        try {
            builder.build();
            fail();
        } catch (IllegalArgumentException expected) { }
    }
}
