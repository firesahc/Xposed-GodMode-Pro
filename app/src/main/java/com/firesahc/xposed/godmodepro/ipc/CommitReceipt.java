package com.firesahc.xposed.godmodepro.ipc;

import android.os.Bundle;
import java.util.UUID;

/** V10 change replies are bound to a single request. Target pages cannot confirm writes. */
public record CommitReceipt(Reason reason, boolean canUndo) {
    public static final String STATUS = "commitStatus";
    private static final String REQUEST = "commitRequest";
    private static final String REASON = "commitReason";
    private static final String UNDO = "canUndo";

    public enum Status { CONFIRMED, REJECTED, UNKNOWN }

    public enum Reason {
        APPLIED(Status.CONFIRMED),
        CONFLICT(Status.REJECTED),
        NO_UNDO(Status.REJECTED),
        UNAVAILABLE(Status.REJECTED),
        UNCONFIRMED(Status.UNKNOWN);

        public final Status status;
        Reason(Status status) { this.status = status; }
    }

    public CommitReceipt {
        if (reason == null || canUndo && (reason == Reason.UNCONFIRMED || reason == Reason.NO_UNDO))
            throw new IllegalArgumentException("Inconsistent commit receipt");
    }

    public Bundle encode(String request) {
        requireRequest(request);
        Bundle reply = new Bundle();
        reply.putString(REQUEST, request);
        reply.putString(STATUS, reason.status.name());
        reply.putString(REASON, reason.name());
        reply.putBoolean(UNDO, canUndo);
        return reply;
    }

    @SuppressWarnings("deprecation") // getBoolean would silently convert a missing or mistyped field to false.
    public static CommitReceipt decode(String expected, Bundle reply) {
        if (reply == null || reply.size() != 4) throw new IllegalArgumentException("Invalid commit envelope");
        return decode(expected, reply.get(REQUEST), reply.get(STATUS), reply.get(REASON), reply.get(UNDO));
    }

    static CommitReceipt decode(String expected, Object request, Object status, Object reason, Object undo) {
        requireRequest(expected);
        if (!expected.equals(request)
                || !(reason instanceof String value) || !(undo instanceof Boolean canUndo))
            throw new IllegalArgumentException("Missing or stale commit receipt");
        Reason parsed = Reason.valueOf(value);
        if (!parsed.status.name().equals(status)) throw new IllegalArgumentException("Invalid commit status");
        return new CommitReceipt(parsed, canUndo);
    }

    private static void requireRequest(String request) {
        if (request == null || !UUID.fromString(request).toString().equals(request))
            throw new IllegalArgumentException("Invalid commit request");
    }
}
