package com.firesahc.xposed.godmodepro.ipc;

import org.junit.Test;

import static com.firesahc.xposed.godmodepro.ipc.CommitReceipt.Reason.*;
import static com.firesahc.xposed.godmodepro.ipc.CommitReceipt.decode;
import static org.junit.Assert.*;

public class CommitReceiptTest {
    private static final String REQUEST = "5639b8cd-419b-488a-bdc6-a68e344be931";

    @Test public void invalidRequestIdNeverConfirmsEvenIfEchoed() {
        assertThrows(IllegalArgumentException.class,
                () -> decode("bad", "bad", "CONFIRMED", "APPLIED", true));
    }

    @Test public void confirmedRejectedAndUnknownAreDistinct() {
        assertEquals(new CommitReceipt(APPLIED, true), decode(REQUEST, REQUEST, "CONFIRMED", "APPLIED", true));
        assertEquals(new CommitReceipt(APPLIED, false), decode(REQUEST, REQUEST, "CONFIRMED", "APPLIED", false));
        assertEquals(new CommitReceipt(CONFLICT, true), decode(REQUEST, REQUEST, "REJECTED", "CONFLICT", true));
        assertEquals(new CommitReceipt(NO_UNDO, false), decode(REQUEST, REQUEST, "REJECTED", "NO_UNDO", false));
        assertEquals(new CommitReceipt(UNAVAILABLE, true), decode(REQUEST, REQUEST, "REJECTED", "UNAVAILABLE", true));
        assertEquals(new CommitReceipt(UNCONFIRMED, false), decode(REQUEST, REQUEST, "UNKNOWN", "UNCONFIRMED", false));
    }

    @Test public void missingMistypedAndCrossRequestDataCannotConfirm() {
        for (Object[] fields : new Object[][]{
                {null, "CONFIRMED", "APPLIED", true},
                {"6ee8e310-dc5b-40ca-8c91-9a7614d7da66", "CONFIRMED", "APPLIED", true},
                {REQUEST, null, "APPLIED", true},
                {REQUEST, true, "APPLIED", true},
                {REQUEST, "CONFIRMED", null, true},
                {REQUEST, "CONFIRMED", "APPLIED", null},
                {REQUEST, "CONFIRMED", "APPLIED", "false"},
                {REQUEST, "CONFIRMED", "UNRECOGNIZED", true},
                {REQUEST, "CONFIRMED", "CONFLICT", true},
                {REQUEST, "UNKNOWN", "APPLIED", false},
                {REQUEST, "UNKNOWN", "UNCONFIRMED", true},
                {REQUEST, "REJECTED", "NO_UNDO", true}
        }) assertThrows(IllegalArgumentException.class,
                () -> decode(REQUEST, fields[0], fields[1], fields[2], fields[3]));
    }
}
