package com.firesahc.xposed.godmodepro.diagnostics.core;

import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticCodes;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticEvent;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticLevel;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticRole;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class DiagnosticRuntimeTest {
    private static String label(DiagnosticCodes.Code code, DiagnosticRole role, String reason) {
        return DiagnosticRuntime.fallbackLabel(DiagnosticEvent.builder(code, DiagnosticLevel.ERROR,
                role, "private-source").errorCode(reason).build());
    }

    @Test public void targetStartupFallbackOnlyIncludesValidatedReasons() {
        for (String reason : new String[]{"TARGET_IDENTITY_MISMATCH", "TARGET_CONTEXT_UNAVAILABLE",
                "TARGET_APPLICATION_UNAVAILABLE"}) {
            assertEquals("module.init " + reason,
                    label(DiagnosticCodes.Code.MODULE_INIT, DiagnosticRole.TARGET, reason));
        }
        assertEquals("module.init", label(DiagnosticCodes.Code.MODULE_INIT, DiagnosticRole.TARGET, "private data"));
        assertEquals("module.init", label(DiagnosticCodes.Code.MODULE_INIT, DiagnosticRole.TARGET, null));
        assertEquals("module.init", label(DiagnosticCodes.Code.MODULE_INIT, DiagnosticRole.SYSTEM, "UNSUPPORTED_RUNTIME"));
        assertEquals(DiagnosticCodes.Code.LINK_LOST.wireName(),
                label(DiagnosticCodes.Code.LINK_LOST, DiagnosticRole.TARGET, "AUTHORITY_UNAVAILABLE"));
    }
}
