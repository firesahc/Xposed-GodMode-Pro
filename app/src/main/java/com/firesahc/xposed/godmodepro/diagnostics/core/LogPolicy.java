package com.firesahc.xposed.godmodepro.diagnostics.core;

import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticLevel;

/** The version changes even when toggling off and back on with the same settings. */
public record LogPolicy(long generation, long version, int mode, String target, long until) {
    public static final int ACCEPTED = 0, BUSY = 1, STALE = 2, INVALID = 3, DISABLED = 4;
    public static final LogPolicy UNKNOWN = new LogPolicy(0, 0, 0, "", 0);
    public static final String ACTION = "com.firesahc.xposed.godmodepro.LOG_INGEST_V1";

    public boolean known() { return generation > 0 && version != 0 && mode >= 0 && mode <= 3 && target != null; }

    public boolean allows(DiagnosticLevel level, String app, long now) {
        if (!known() || mode == 0) return false;
        if (level.isAtLeast(DiagnosticLevel.WARN)) return true;
        if (level == DiagnosticLevel.INFO) return mode >= 2;
        return level == DiagnosticLevel.DEBUG && mode == 3 && now < until && target.equals(app);
    }

    public String[] wire(String receiver) {
        boolean detailed = mode == 3 && (receiver == null || target.equals(receiver));
        return new String[]{Long.toString(generation), Long.toString(version),
                Integer.toString(detailed ? 3 : Math.min(mode, 2)), detailed ? target : "",
                Long.toString(detailed ? until : 0)};
    }

    public static LogPolicy read(String[] fields) {
        if (fields == null || fields.length != 5) return UNKNOWN;
        var policy = new LogPolicy(Long.parseLong(fields[0]), Long.parseLong(fields[1]),
                Integer.parseInt(fields[2]), fields[3], Long.parseLong(fields[4]));
        if (!policy.known()) return UNKNOWN;
        if (policy.mode == 3) {
            if (policy.until <= 0 || policy.target.length() > 255
                    || !policy.target.matches("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")) return UNKNOWN;
        } else if (!policy.target.isEmpty() || policy.until != 0) return UNKNOWN;
        return policy;
    }
}
