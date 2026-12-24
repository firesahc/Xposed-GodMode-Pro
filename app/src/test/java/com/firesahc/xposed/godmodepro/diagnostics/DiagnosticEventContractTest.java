package com.firesahc.xposed.godmodepro.diagnostics;

import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticCodes;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticEvent;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticLevel;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticRole;
import com.firesahc.xposed.godmodepro.diagnostics.core.EventJsonCodec;
import org.junit.Test;

import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.junit.Assert.assertThrows;
import static com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticCodes.Code.*;
import static com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticRole.*;

public class DiagnosticEventContractTest {
    private static DiagnosticEvent.Builder event(DiagnosticCodes.Code code, DiagnosticRole role) {
        return DiagnosticEvent.builder(code, code.minimumLevel(), role, "source");
    }

    @Test public void validatesProducerSpecificFieldsAndLabels() {
        for (var code : DiagnosticCodes.Code.values()) DiagnosticCodes.allowedFields(code);
        DiagnosticCodes.validate(event(EDIT_COMMAND, TARGET).windowSeq(1L).outcome("CAPTURE_READY").build());
        DiagnosticCodes.validate(event(EDIT_COMMAND, MANAGER).phase("UNDO").traceRef("request")
                .outcome("REQUESTED").build());
        DiagnosticCodes.validate(event(STORAGE_FAILED, SYSTEM).authorityId("scope")
                .errorCode("STORAGE_NOT_READY").build());
        DiagnosticCodes.validate(event(STORAGE_FAILED, MANAGER).phase("LOAD").build());
        DiagnosticCodes.validate(event(MATCH_WINDOW, TARGET).phase("EVALUATION").windowSeq(1L)
                .count(4L).durationUs(30L).authorityId("scope").appRef("owner").build());
        DiagnosticCodes.validate(event(MANAGER_UNCAUGHT, MANAGER).errorCode("IllegalStateException")
                .frame("com.firesahc.xposed.godmodepro.manager.Main#<init>").build());
        for (var invalid : new DiagnosticEvent[]{
                event(EDIT_COMMAND, TARGET).outcome("REQUESTED").build(),
                event(EDIT_COMMAND, MANAGER).windowSeq(1L).build(),
                event(STORAGE_FAILED, MANAGER).errorCode("STORAGE_NOT_READY").build(),
                event(COMMIT_CONFIRMED, TARGET).build(),
                event(MATCH_WINDOW, TARGET).firstNs(3L).lastNs(1L).build(),
                event(MANAGER_UNCAUGHT, MANAGER).frame("private").build()})
            assertThrows(IllegalArgumentException.class, () -> DiagnosticCodes.validate(invalid));
    }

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
