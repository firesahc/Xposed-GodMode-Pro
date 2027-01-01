package com.firesahc.xposed.godmodepro.manager.overlay;

import java.util.ArrayDeque;

/** Main-thread queue. Only the current command is submitted to the IPC worker. */
final class EditorCommands {
    /** Main-thread only. Cancellation consumes the request just like a successful import. */
    static final class ImageRequest {
        final String ticket;
        private final long session;
        private boolean consumed;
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
    }

    private final ArrayDeque<String> pending = new ArrayDeque<>();
    private volatile long session;
    // One command is in flight. The worker records its receipt before optional image I/O
    // and page reset. Only this hand-off and session invalidation cross threads.
    private String receipt;

    synchronized void received(long owner, String message) {
        if (owner == session) receipt = message;
    }

    synchronized String takeReceipt() {
        String message = receipt;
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
        return action + ":" + version + ":" + position;
    }

    static String condition(String page, long version, int position, String options) {
        if ("elements".equals(page)) return "condition:" + options;
        if (!"evidence".equals(page) || position < 0) return null;
        return candidate("evidenceCondition", version, position) + ":" + options;
    }

    synchronized String invalidate() {
        session++;
        pending.clear();
        return takeReceipt();
    }

    void offer(String action) {
        // A finger can cross hundreds of positions during one round trip. Do not
        // discard a release, a discrete step, or any command between gestures.
        String last = pending.peekLast();
        if (last != null && last.startsWith("seek:")
                && (action.startsWith("seek:") || action.startsWith("finish:"))) {
            pending.removeLast();
        }
        pending.addLast(action);
    }

    boolean hasBarrier() {
        String last = pending.peekLast();
        return last != null && !last.startsWith("seek:");
    }

    String poll() { return pending.pollFirst(); }
}
