package com.firesahc.xposed.godmodepro.inject;

import org.junit.Test;

import static com.firesahc.xposed.godmodepro.inject.TargetIdentity.Decision.*;
import static com.firesahc.xposed.godmodepro.inject.TargetIdentity.decide;
import static org.junit.Assert.assertEquals;

public class TargetIdentityTest {
    private static final String PKG = "example.target";
    private static final int UID = 10283;
    private static final TargetIdentity APP = new TargetIdentity(PKG, PKG, PKG, UID);
    private static final TargetIdentity WRAPPER = new TargetIdentity("", PKG, PKG, UID);

    @Test public void ordinaryApplicationStartsBeforeCreate() {
        assertEquals(START, decide(PKG, UID, APP, APP, true, false));
    }

    @Test public void wrapperAlreadyReplacedInMainProcess() {
        assertEquals(DEFER, decide(PKG, UID, WRAPPER, null, false, false));
        assertEquals(START, decide(PKG, UID, WRAPPER, APP, false, true));
    }

    @Test public void serviceReplacesWrapperDuringCreate() {
        assertEquals(DEFER, decide(PKG, UID, WRAPPER, WRAPPER, true, false));
        assertEquals(START, decide(PKG, UID, WRAPPER, APP, false, true));
    }

    @Test public void distinctInstanceDefersEvenWithCorrectName() {
        assertEquals(DEFER, decide(PKG, UID, APP, null, false, false));
        assertEquals(START, decide(PKG, UID, APP, APP, false, true));
    }

    @Test public void missingContextCanOnlyDeferOnce() {
        assertEquals(DEFER, decide(PKG, UID, null, null, false, false));
        assertEquals(TARGET_CONTEXT_UNAVAILABLE, decide(PKG, UID, null, APP, false, true));
        assertEquals(TARGET_APPLICATION_UNAVAILABLE, decide(PKG, UID, APP, null, false, true));
        assertEquals(TARGET_APPLICATION_UNAVAILABLE, decide(PKG, UID, WRAPPER, WRAPPER, true, true));
        TargetIdentity unnamed = new TargetIdentity(null, PKG, PKG, UID);
        assertEquals(START, decide(PKG, UID, unnamed, APP, false, true));
        assertEquals(TARGET_APPLICATION_UNAVAILABLE, decide(PKG, UID, APP, unnamed, false, true));
    }

    @Test public void rejectConflictingOwnerOrPackageOnEitherInstance() {
        assertEquals(TARGET_IDENTITY_MISMATCH, decide(null, UID, APP, APP, true, false));
        assertEquals(TARGET_IDENTITY_MISMATCH, decide("", UID, APP, APP, true, false));
        for (TargetIdentity bad : new TargetIdentity[]{
                new TargetIdentity("other", PKG, PKG, UID), new TargetIdentity(PKG, "other", PKG, UID),
                new TargetIdentity(PKG, PKG, "other", UID), new TargetIdentity(PKG, PKG, PKG, UID + 1)}) {
            assertEquals(TARGET_IDENTITY_MISMATCH, decide(PKG, UID, bad, null, false, false));
            assertEquals(TARGET_IDENTITY_MISMATCH, decide(PKG, UID, bad, APP, false, true));
            assertEquals(TARGET_IDENTITY_MISMATCH, decide(PKG, UID, WRAPPER, bad, false, true));
        }
    }
}
