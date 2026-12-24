package com.firesahc.xposed.godmodepro.diagnostics.core;

import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticLevel;
import org.junit.Test;

import java.util.EnumSet;

import static com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticLevel.*;
import static org.junit.Assert.*;

public class LogPolicyTest {
    @Test public void onlyExplicitBusyOnAtomicChannelMayRetryOnce() {
        var relay = new RemoteEvents(null, 8) {
            @Override protected void pump() {}
        };
        var target = new RemoteEvents("app.a", 8) {
            @Override protected void pump() {}
        };
        assertFalse(relay.shouldRetry(LogPolicy.BUSY, 0));
        relay.atomicIngress = true;
        for (RemoteEvents sink : new RemoteEvents[]{relay, target}) {
            assertTrue(sink.shouldRetry(LogPolicy.BUSY, 0));
            assertFalse(sink.shouldRetry(LogPolicy.BUSY, 1));
            assertFalse(sink.shouldRetry(LogPolicy.STALE, 0));
            assertFalse(sink.shouldRetry(LogPolicy.INVALID, 0));
            assertFalse(sink.shouldRetry(LogPolicy.DISABLED, 0));
        }
    }

    @Test public void unknownGenerationDoesNotBuildContentAndSignedVersionsAreValid() {
        var sink = new RemoteEvents("app.a", 8, () -> 0L) {
            @Override protected void pump() {}
        };
        assertFalse(sink.tryEmit(() -> { throw new AssertionError(); }));
        assertEquals(1, sink.pending(RemoteEvents.Loss.UNKNOWN_GENERATION));
        assertEquals(0, sink.local.size());
        levels(new LogPolicy(0, -7, 3, "app.a", 100), "app.a", 1);
        levels(LogPolicy.read(new LogPolicy(1, -7, 2, "", 0).wire(null)), null, 1, ERROR, WARN, INFO);
    }

    private static final LogPolicy DETAIL = new LogPolicy(17, 23, 3, "app.a", 100);

    @Test public void malformedScopesCannotEnableDetail() {
        assertEquals(LogPolicy.UNKNOWN, LogPolicy.read(new String[]{"1", "2", "3", "", "100"}));
        assertEquals(LogPolicy.UNKNOWN, LogPolicy.read(new String[]{"1", "2", "2", "app.a", "100"}));
        assertEquals(LogPolicy.UNKNOWN, LogPolicy.read(new String[]{"1", "2", "3", "app.a", "-1"}));
    }

    private static void levels(LogPolicy policy, String app, long now, DiagnosticLevel... expected) {
        EnumSet<DiagnosticLevel> actual = EnumSet.noneOf(DiagnosticLevel.class);
        for (DiagnosticLevel level : DiagnosticLevel.values()) {
            if (policy.allows(level, app, now)) actual.add(level);
        }
        assertEquals(java.util.Set.of(expected), actual);
    }

    @Test public void ordinaryModesNeverAllowDebugOrTrace() {
        levels(LogPolicy.UNKNOWN, null, 0);
        levels(new LogPolicy(1, 2, 0, "app.a", 100), "app.a", 1);
        levels(new LogPolicy(1, 3, 1, "", 0), null, 1, ERROR, WARN);
        levels(new LogPolicy(1, 4, 2, "", 0), "app.b", 1, ERROR, WARN, INFO);
    }

    @Test public void detailRequiresExactTargetAndExpiresAtDeadline() {
        levels(DETAIL, "app.a", 99, ERROR, WARN, INFO, DEBUG);
        levels(DETAIL, "app.a", 100, ERROR, WARN, INFO);
        levels(DETAIL, "app.a", 101, ERROR, WARN, INFO);
        levels(DETAIL, "app.ab", 99, ERROR, WARN, INFO);
        levels(DETAIL, null, 99, ERROR, WARN, INFO);
    }

    @Test public void wireDisclosesScopeOnlyToRelayAndSelectedTarget() {
        assertEquals(DETAIL, LogPolicy.read(DETAIL.wire(null)));
        assertEquals(DETAIL, LogPolicy.read(DETAIL.wire("app.a")));
        assertArrayEquals(new String[]{"17", "23", "2", "", "0"}, DETAIL.wire("app.b"));
        levels(LogPolicy.read(DETAIL.wire("app.b")), "app.a", 99, ERROR, WARN, INFO);
    }

    @Test public void ordinaryWireClearsOldScopeAndPreservesVersionAcrossToggles() {
        for (int mode = 0; mode <= 2; mode++) {
            long version = Long.MAX_VALUE - mode;
            LogPolicy policy = new LogPolicy(17, version, mode, "app.a", 100);
            assertEquals(new LogPolicy(17, version, mode, "", 0), LogPolicy.read(policy.wire(null)));
        }
    }

    @Test public void invalidWireShapeDefaultsToUnknownAndBadNumbersThrow() {
        assertEquals(LogPolicy.UNKNOWN, LogPolicy.read(null));
        assertEquals(LogPolicy.UNKNOWN, LogPolicy.read(new String[4]));
        assertEquals(LogPolicy.UNKNOWN, LogPolicy.read(new String[6]));
        assertThrows(NumberFormatException.class,
                () -> LogPolicy.read(new String[]{"1", "2", "bad", "", "0"}));
    }
}
