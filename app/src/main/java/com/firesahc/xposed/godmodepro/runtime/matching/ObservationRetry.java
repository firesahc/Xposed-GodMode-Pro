package com.firesahc.xposed.godmodepro.runtime.matching;

/**
 * Per existing effect, scoped to the same rule version, session and binding.
 * Uses monotonic uptime. Call at the deadline even if there is no new frame.
 */
public final class ObservationRetry {
    public static final long TIMEOUT_MS = 200;
    public enum Decision { HOLD_UNTIL_DEADLINE, RELEASE_IF_OWNED, FORGET }

    private long deadline;
    private boolean pending;

    public long deadline() {
        if (!pending) throw new IllegalStateException("No retry pending");
        return deadline;
    }

    /** A complete evaluation supersedes the retry and reconciles its own desired set. */
    public void cancel() {
        pending = false;
    }

    /** Repeated partial frames cannot extend the original deadline. */
    public Decision incomplete(long now, boolean stillApplicable, boolean ownsEffect) {
        if (!stillApplicable || !ownsEffect || (pending && now >= deadline)) {
            cancel();
            return ownsEffect ? Decision.RELEASE_IF_OWNED : Decision.FORGET;
        }
        if (!pending) {
            deadline = now + TIMEOUT_MS;
            pending = true;
        }
        return Decision.HOLD_UNTIL_DEADLINE;
    }
}
