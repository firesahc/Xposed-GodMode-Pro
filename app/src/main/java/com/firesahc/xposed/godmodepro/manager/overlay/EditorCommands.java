package com.firesahc.xposed.godmodepro.manager.overlay;

import com.firesahc.xposed.godmodepro.manager.control.CommitFeedback;
import com.firesahc.xposed.godmodepro.ipc.EditorCommand;
import java.util.ArrayDeque;

/** Main-thread queue. Only the current command is submitted to the IPC worker. */
final class EditorCommands {
    /** Main-thread only. Cancellation consumes the request just like a successful import. */
    static final class ImageRequest {
        final String ticket;
        private final long session;
        private boolean consumed;
        private boolean replied;
        private String image;

        ImageRequest(String ticket, long session) {
            this.ticket = ticket;
            this.session = session;
        }

        boolean accept(String result, long current, String value) {
            if (consumed || session != current || !ticket.equals(result)) return false;
            consumed = true;
            image = value;
            return true;
        }

        String image() { return image; }

        enum Recovery { RESTORE, RESELECT, IGNORE }

        Recovery reply(long current, String restoredTicket, String reselectTicket) {
            if (!consumed || replied || session != current) return Recovery.IGNORE;
            replied = true;
            if (restoredTicket != null)
                return reselectTicket == null && ticket.equals(restoredTicket) ? Recovery.RESTORE : Recovery.IGNORE;
            return ticket.equals(reselectTicket) ? Recovery.RESELECT : Recovery.IGNORE;
        }
    }

    // Freeze UI-owned intent before leaving the main thread. Only the worker reads
    // current() off-thread. Never use a mutable target or mode after a Binder wait.
    record Flight(String action, String target, boolean manual, long session, long generation, long started) {
        // Split-screen manual selection may remain visible without holding focus.
        boolean canResumePick(String foreground, boolean visible) {
            return target != null && (manual ? visible : target.equals(foreground));
        }
    }

    private static final long STALL_MS = 6_000;
    private volatile Flight inFlight;

    Flight begin(String action, String target, boolean manual, long generation, long now) {
        if (busy()) throw new IllegalStateException("Concurrent editor request");
        return inFlight = new Flight(action, target, manual, session, generation, now);
    }

    boolean busy() { return inFlight != null; }

    boolean stalled(long now) {
        Flight work = inFlight;
        return work != null && now - work.started > STALL_MS;
    }

    boolean current(Flight work, EditorAccess access) {
        return access.current(work.generation) && inFlight == work && session == work.session;
    }

    // A switch invalidates the reply, but the original worker still owns its slot
    // until it returns. A duplicate callback cannot release a subsequent request.
    boolean retire(Flight work) {
        if (inFlight != work) return false;
        inFlight = null;
        return true;
    }

    private final ArrayDeque<String> pending = new ArrayDeque<>();
    private volatile long session;
    // One command is in flight. The worker records its receipt before optional image I/O
    // and page reset. Receipt hand-off and invalidation share the same monitor.
    private CommitFeedback receipt;

    synchronized void received(long owner, CommitFeedback message) {
        if (owner == session) receipt = message;
    }

    synchronized CommitFeedback takeReceipt() {
        CommitFeedback message = receipt;
        receipt = null;
        return message;
    }

    // A manual choice in split screen survives polls until release or loss of visibility.
    static String heartbeat(boolean choosing, boolean manual, boolean connected, boolean editing, boolean dragging) {
        if (choosing) return "targets";
        return connected && (manual || editing || dragging) ? "status" : "follow";
    }

    long session() { return session; }

    static String candidate(String action, long version, int position) {
        return EditorCommand.coordinate(action, version, position);
    }

    record Input(long session, String target, long window, String page, String selection,
                 String mode, String role, int evidenceSlot, long version, int position) {}

    static String condition(String page, long version, int position, String id, String mode, String options) {
        if ("elements".equals(page))
            return id == null || mode == null ? null : EditorCommand.selected("condition", id, mode, options);
        if (!"evidence".equals(page) || position < 0) return null;
        return candidate("evidenceCondition", version, position) + ":" + options;
    }

    synchronized CommitFeedback invalidate() {
        session++;
        pending.clear();
        return takeReceipt();
    }

    static boolean isSeek(String action) {
        return action != null && action.startsWith("seek:");
    }

    void offer(String action) {
        // A finger can cross hundreds of positions during one round trip. Do not
        // discard a release, a discrete step, or any command between gestures.
        String last = pending.peekLast();
        if (isSeek(last) && (isSeek(action) || action.startsWith("finish:"))) {
            pending.removeLast();
        }
        pending.addLast(action);
    }

    boolean hasBarrier() {
        String last = pending.peekLast();
        return last != null && !isSeek(last);
    }

    String poll() { return pending.pollFirst(); }
}
