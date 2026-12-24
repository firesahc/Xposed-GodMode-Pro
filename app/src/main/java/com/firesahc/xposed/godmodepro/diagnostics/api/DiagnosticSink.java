package com.firesahc.xposed.godmodepro.diagnostics.api;

import java.util.function.Supplier;

public interface DiagnosticSink {
    boolean tryEmit(DiagnosticEvent event);
    default boolean tryEmit(EventSpec spec) {
        return spec != null && tryEmit(spec.factory());
    }
    boolean tryEmit(Supplier<DiagnosticEvent> factory);
    boolean tryEmitImmediate(CrashSpec crash);

    record EventSpec(DiagnosticCodes.Code code, DiagnosticLevel level, DiagnosticRole role, String appRef,
                     Supplier<DiagnosticEvent> factory) {
        public EventSpec {
            if (code == null || level == null || role == null || factory == null) {
                throw new IllegalArgumentException("event spec is incomplete");
            }
        }
    }

    record CrashSpec(String sourceId, String errorCode, long wallTimeMs, long elapsedNanos) {
        public CrashSpec {
            if (sourceId == null || sourceId.trim().isEmpty()) throw new IllegalArgumentException("sourceId is required");
            if (errorCode == null || errorCode.trim().isEmpty()) throw new IllegalArgumentException("errorCode is required");
            if (wallTimeMs < 0 || elapsedNanos < 0) throw new IllegalArgumentException("time must be non-negative");
        }
    }
}
