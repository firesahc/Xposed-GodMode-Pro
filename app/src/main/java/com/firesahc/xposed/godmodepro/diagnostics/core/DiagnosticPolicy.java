package com.firesahc.xposed.godmodepro.diagnostics.core;

import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticCodes;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticLevel;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticRole;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

public final class DiagnosticPolicy {
    private final boolean enabled;
    private final DiagnosticLevel minimumLevel;
    private final Set<DiagnosticRole> roles;
    private final String detailedAppRef;
    private final long detailedUntilMs;

    private DiagnosticPolicy(Builder builder) {
        enabled = builder.enabled;
        minimumLevel = builder.minimumLevel;
        roles = Collections.unmodifiableSet(new HashSet<>(builder.roles));
        detailedAppRef = builder.detailedAppRef;
        detailedUntilMs = builder.detailedUntilMs;
    }

    public static Builder builder() { return new Builder(); }

    public boolean enabled() { return enabled; }
    public DiagnosticLevel minimumLevel() { return minimumLevel; }
    public boolean allows(DiagnosticCodes.Code code, DiagnosticLevel level, DiagnosticRole role, String appRef, long nowMs) {
        if (!enabled || code == null || level == null || role == null) return false;
        if (!roles.isEmpty() && !roles.contains(role)) return false;
        if (level == DiagnosticLevel.DEBUG || level == DiagnosticLevel.TRACE) {
            return detailedAppRef != null && detailedAppRef.equals(appRef) && nowMs < detailedUntilMs;
        }
        return level.isAtLeast(minimumLevel);
    }

    public static final class Builder {
        private boolean enabled = true;
        private DiagnosticLevel minimumLevel = DiagnosticLevel.INFO;
        private final Set<DiagnosticRole> roles = new HashSet<>();
        private String detailedAppRef;
        private long detailedUntilMs;

        public Builder enabled(boolean value) { enabled = value; return this; }
        public Builder minimumLevel(DiagnosticLevel value) {
            if (value == null) throw new IllegalArgumentException("minimumLevel is required");
            minimumLevel = value;
            return this;
        }
        public Builder role(DiagnosticRole value) { if (value != null) roles.add(value); return this; }
        public Builder detailedApp(String appRef, long untilMs) {
            if (appRef == null || appRef.trim().isEmpty() || untilMs < 0) throw new IllegalArgumentException("invalid detailed app");
            detailedAppRef = appRef;
            detailedUntilMs = untilMs;
            return this;
        }
        public DiagnosticPolicy build() { return new DiagnosticPolicy(this); }
    }
}
