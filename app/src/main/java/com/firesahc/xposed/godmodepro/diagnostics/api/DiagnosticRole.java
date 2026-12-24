package com.firesahc.xposed.godmodepro.diagnostics.api;

public enum DiagnosticRole {
    MANAGER,
    SYSTEM,
    TARGET;

    public int wireValue() {
        return ordinal();
    }

    public static DiagnosticRole fromWireValue(int value) {
        if (value < 0 || value >= values().length) throw new IllegalArgumentException("invalid role");
        return values()[value];
    }
}
