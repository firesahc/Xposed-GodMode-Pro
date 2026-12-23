package com.firesahc.xposed.godmodepro.authority;

import android.app.ActivityManager.RunningAppProcessInfo;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.*;

public class ForegroundTargetsTest {
    private final ForegroundTargets targets = new ForegroundTargets();
    private static final String A = "example.app:1", B = "example.app:2";

    @Test public void samePackageProcessesDoNotShareFocusOrReceiveAnAmbiguousGrant() {
        targets.report(A, true, true);
        targets.report(B, true, false);
        assertTrue(targets.accepts(A));
        assertFalse(targets.accepts(B));
        targets.report(B, true, true);
        assertNull(targets.candidate());
        assertFalse(targets.accepts(A));
        assertEquals(List.of(A, B), targets.options());
        targets.report(A, false, false);
        assertEquals(B, targets.candidate());
        assertEquals(List.of(B), targets.options());
    }

    @Test public void editingOverlayCanKeepVisibleDraftButCannotAuthorizeAutomaticWrites() {
        targets.report(A, true, true);
        targets.report(A, true, false);
        assertTrue(targets.visible(A));
        assertFalse(targets.accepts(A));
        assertNull(targets.candidate());
        targets.report(A, true, true);
        assertTrue(targets.accepts(A));
        targets.report(A, false, true);
        assertFalse(targets.visible(A));
        assertNull(targets.candidate());
    }

    @Test public void foregroundServiceIsNotEvidenceOfAnEditableActivity() {
        assertTrue(ForegroundTargets.eligible(RunningAppProcessInfo.IMPORTANCE_FOREGROUND, true));
        assertFalse(ForegroundTargets.eligible(RunningAppProcessInfo.IMPORTANCE_VISIBLE, true));
        assertTrue(ForegroundTargets.eligible(RunningAppProcessInfo.IMPORTANCE_VISIBLE, false));
        assertFalse(ForegroundTargets.eligible(RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE, false));
        assertFalse(ForegroundTargets.eligible(RunningAppProcessInfo.IMPORTANCE_CACHED, false));
    }
}
