package com.firesahc.xposed.godmodepro.diagnostics.store;

/** Minimal severity used by the local writer until the shared diagnostics API exists. */
public enum DiagnosticLevel {
    TRACE,
    DEBUG,
    INFO,
    WARN,
    ERROR;

    boolean isAtLeast(DiagnosticLevel minimum) {
        return ordinal() >= minimum.ordinal();
    }
}
