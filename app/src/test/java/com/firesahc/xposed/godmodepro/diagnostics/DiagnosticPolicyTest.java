package com.firesahc.xposed.godmodepro.diagnostics;

import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticCodes;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticEvent;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticLevel;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticRole;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticSink;
import com.firesahc.xposed.godmodepro.diagnostics.core.BoundedEventBuffer;
import com.firesahc.xposed.godmodepro.diagnostics.core.BufferedDiagnosticSink;
import com.firesahc.xposed.godmodepro.diagnostics.core.DiagnosticPolicy;
import org.junit.Test;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class DiagnosticPolicyTest {
    @Test public void disabledPolicyDoesNotInvokeEventFactory() {
        BufferedDiagnosticSink sink = new BufferedDiagnosticSink(
                DiagnosticPolicy.builder().enabled(false).build(), new BoundedEventBuffer(4, 4096));
        AtomicBoolean invoked = new AtomicBoolean();
        DiagnosticSink.EventSpec spec = new DiagnosticSink.EventSpec(
                DiagnosticCodes.Code.MATCH_WINDOW, DiagnosticLevel.DEBUG, DiagnosticRole.TARGET, "app",
                () -> { invoked.set(true); return event(); });

        assertFalse(sink.tryEmit(spec));
        assertFalse(invoked.get());
    }

    @Test public void detailedModeIsScopedToAppAndExpires() {
        DiagnosticPolicy policy = DiagnosticPolicy.builder().minimumLevel(DiagnosticLevel.INFO)
                .detailedApp("app-a", 100).build();
        assertTrue(policy.allows(DiagnosticCodes.Code.MATCH_WINDOW, DiagnosticLevel.DEBUG,
                DiagnosticRole.TARGET, "app-a", 99));
        assertFalse(policy.allows(DiagnosticCodes.Code.MATCH_WINDOW, DiagnosticLevel.DEBUG,
                DiagnosticRole.TARGET, "app-b", 99));
        assertFalse(policy.allows(DiagnosticCodes.Code.MATCH_WINDOW, DiagnosticLevel.DEBUG,
                DiagnosticRole.TARGET, "app-a", 100));
    }

    private static DiagnosticEvent event() {
        return DiagnosticEvent.builder(DiagnosticCodes.Code.MATCH_WINDOW, DiagnosticLevel.DEBUG,
                DiagnosticRole.TARGET, "target").build();
    }
}
