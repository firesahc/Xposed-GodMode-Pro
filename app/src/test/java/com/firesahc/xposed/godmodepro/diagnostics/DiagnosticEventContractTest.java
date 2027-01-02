package com.firesahc.xposed.godmodepro.diagnostics;

import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticCodes;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticEvent;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticLevel;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticRole;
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
        for (String phase : new String[]{"BIND", "TRANSACT", "VALIDATE"})
            DiagnosticCodes.validate(event(STORAGE_FAILED, SYSTEM).phase(phase)
                    .durationUs(10L).errorCode("STORAGE_NOT_READY").build());
        DiagnosticCodes.validate(event(SNAPSHOT_LOAD, SYSTEM).durationUs(10L).build());
        DiagnosticCodes.validate(event(STORAGE_FAILED, MANAGER).phase("LOAD").build());
        DiagnosticCodes.validate(event(MATCH_WINDOW, TARGET).phase("EVALUATION").windowSeq(1L)
                .count(4L).durationUs(30L).authorityId("scope").appRef("owner").build());
        DiagnosticCodes.validate(event(MANAGER_UNCAUGHT, MANAGER).errorCode("IllegalStateException")
                .frame("com.firesahc.xposed.godmodepro.manager.Main#<init>").build());
        for (var invalid : new DiagnosticEvent[]{
                event(EDIT_COMMAND, TARGET).outcome("REQUESTED").build(),
                event(EDIT_COMMAND, MANAGER).windowSeq(1L).build(),
                event(STORAGE_FAILED, MANAGER).phase("BIND").build(),
                event(STORAGE_FAILED, SYSTEM).phase("LOAD").build(),
                event(STORAGE_FAILED, MANAGER).errorCode("STORAGE_NOT_READY").build(),
                event(COMMIT_CONFIRMED, TARGET).build(),
                event(MATCH_WINDOW, TARGET).firstNs(3L).lastNs(1L).build(),
                event(MANAGER_UNCAUGHT, MANAGER).frame("private").build()})
            assertThrows(IllegalArgumentException.class, () -> DiagnosticCodes.validate(invalid));
    }

    @Test public void runtimeRevisionAndTransportReasonAreSupported() {
        DiagnosticCodes.validate(event(WINDOW_ATTACH, TARGET).revision(17L).status("DIALOG").build());
        DiagnosticCodes.validate(event(PIPELINE_DROP, SYSTEM).count(8L).reason("UNKNOWN_DELIVERY").build());
        for (var reason : new String[]{"CHECKPOINT_TIMEOUT", "CHECKPOINT_REJECTED", "CHECKPOINT_STALE",
                "CHECKPOINT_UNAVAILABLE"}) {
            DiagnosticCodes.validate(event(PIPELINE_DROP, SYSTEM).count(1L).reason(reason)
                    .firstNs(10L).lastNs(20L).build());
            assertThrows(IllegalArgumentException.class, () -> DiagnosticCodes.validate(
                    event(PIPELINE_DROP, TARGET).count(1L).reason(reason).build()));
        }
        assertThrows(IllegalArgumentException.class, () -> DiagnosticCodes.validate(
                event(PIPELINE_DROP, SYSTEM).count(8L).reason("free text").build()));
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
