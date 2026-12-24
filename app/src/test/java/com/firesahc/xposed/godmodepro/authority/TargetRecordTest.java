package com.firesahc.xposed.godmodepro.authority;

import com.firesahc.xposed.godmodepro.diagnostics.api.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class TargetRecordTest {
    private static DiagnosticEvent.Builder event() {
        return DiagnosticEvent.builder(DiagnosticCodes.Code.MATCH_WINDOW, DiagnosticLevel.DEBUG,
                DiagnosticRole.TARGET, "claimed").status("INCOMPLETE").reason("TITLE_PENDING");
    }

    @Test public void assignsRegistrationAndBootScope() {
        var clean = TargetRecord.checked(event().appRef("claimed").authorityId("claimed").build(), "process", "scope", "owner");
        assertEquals("owner", clean.appRef());
        assertEquals("process", clean.sourceId());
        assertEquals("scope", clean.authorityId());
        assertEquals("scope", clean.bootScope());
    }

    @Test public void rejectsPrivateTextAndOtherDomains() {
        for (var bad : new DiagnosticEvent[]{event().reason("private").build(),event().frame("private").build(),
                event().status("TITLE_PENDING").build(), event().reason("ELEMENT_SELECTOR").build(),
                event().editSeq(2L).build(), event().phase("READY").build(),
                DiagnosticEvent.builder(DiagnosticCodes.Code.TARGET_REGISTER, DiagnosticLevel.INFO,
                        DiagnosticRole.SYSTEM, "s").phase("authority").build(),
                event().ruleRef("private").build(), event().traceRef("private").build(),
                DiagnosticEvent.builder(DiagnosticCodes.Code.STORAGE_COMMITTED, DiagnosticLevel.INFO,
                        DiagnosticRole.TARGET, "t").build()}) {
            try { TargetRecord.checked(bad, "p", "s", "a"); fail(); }
            catch (IllegalArgumentException expected) { }
        }
    }
}
