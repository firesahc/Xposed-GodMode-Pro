package com.firesahc.xposed.godmodepro.inject;

/** Local identity evidence only. Authority still checks the caller's Binder UID. */
record TargetIdentity(String reported, String base, String manifest, int uid) {
    enum Decision {
        START, DEFER, TARGET_IDENTITY_MISMATCH, TARGET_CONTEXT_UNAVAILABLE, TARGET_APPLICATION_UNAVAILABLE
    }

    private boolean conflicts(String expected, int owner) {
        return uid != owner || !expected.equals(base) || !expected.equals(manifest)
                || (reported != null && !reported.isEmpty() && !expected.equals(reported));
    }

    static Decision decide(String expected, int owner, TargetIdentity source,
                           TargetIdentity active, boolean sameInstance, boolean afterCreate) {
        if (expected == null || expected.isEmpty() || (source != null && source.conflicts(expected, owner)))
            return Decision.TARGET_IDENTITY_MISMATCH;
        if (source == null) return afterCreate ? Decision.TARGET_CONTEXT_UNAVAILABLE : Decision.DEFER;
        if (!afterCreate && (!sameInstance || !expected.equals(source.reported))) return Decision.DEFER;
        if (active == null) return Decision.TARGET_APPLICATION_UNAVAILABLE;
        if (active.conflicts(expected, owner)) return Decision.TARGET_IDENTITY_MISMATCH;
        return expected.equals(active.reported) ? Decision.START : Decision.TARGET_APPLICATION_UNAVAILABLE;
    }
}
