package com.firesahc.xposed.godmodepro.diagnostics.api;

public enum DiagnosticLevel {
    ERROR(0),
    WARN(1),
    INFO(2),
    DEBUG(3),
    TRACE(4);

    private final int verbosity;

    DiagnosticLevel(int verbosity) {
        this.verbosity = verbosity;
    }

    public boolean isAtLeast(DiagnosticLevel minimum) {
        return minimum != null && verbosity <= minimum.verbosity;
    }

    public int wireValue() {
        return ordinal();
    }

    public static DiagnosticLevel fromWireValue(int value) {
        if (value < 0 || value >= values().length) throw new IllegalArgumentException("invalid level");
        return values()[value];
    }
}
