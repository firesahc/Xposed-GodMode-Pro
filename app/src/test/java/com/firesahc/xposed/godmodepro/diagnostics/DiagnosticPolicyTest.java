package com.firesahc.xposed.godmodepro.diagnostics;

import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticCodes;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticEvent;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticLevel;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticRole;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticSink;
import com.firesahc.xposed.godmodepro.diagnostics.core.LogPolicy;
import com.firesahc.xposed.godmodepro.diagnostics.core.RemoteEvents;
import org.junit.Test;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class DiagnosticPolicyTest {
    @Test public void disabledPolicyDoesNotInvokeEventFactory() {
        var sink = new RemoteEvents("app.a", 4) {
            { update(new LogPolicy(1, 2, 0, "", 0)); }
            @Override protected void pump() {}
        };
        AtomicBoolean invoked = new AtomicBoolean();
        DiagnosticSink.EventSpec spec = new DiagnosticSink.EventSpec(
                DiagnosticCodes.Code.MATCH_WINDOW, DiagnosticLevel.DEBUG, DiagnosticRole.TARGET, "app",
                () -> { invoked.set(true); return event(); });

        assertFalse(sink.tryEmit(spec));
        assertFalse(invoked.get());
    }

    @Test public void detailedModeIsScopedToAppAndExpires() {
        var policy = new LogPolicy(1, 2, 3, "app.a", 100);
        assertTrue(policy.allows(DiagnosticLevel.DEBUG, "app.a", 99));
        assertFalse(policy.allows(DiagnosticLevel.DEBUG, "app.b", 99));
        assertFalse(policy.allows(DiagnosticLevel.DEBUG, "app.a", 100));
    }

    private static DiagnosticEvent event() {
        return DiagnosticEvent.builder(DiagnosticCodes.Code.MATCH_WINDOW, DiagnosticLevel.DEBUG,
                DiagnosticRole.TARGET, "target").build();
    }
}
