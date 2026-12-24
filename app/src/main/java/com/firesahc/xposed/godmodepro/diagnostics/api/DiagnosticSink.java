package com.firesahc.xposed.godmodepro.diagnostics.api;

import java.util.function.Supplier;

public interface DiagnosticSink {
    boolean tryEmit(DiagnosticEvent event);
    default boolean tryEmit(EventSpec spec) {
        return spec != null && tryEmit(spec.factory());
    }
    boolean tryEmit(Supplier<DiagnosticEvent> factory);

    record EventSpec(DiagnosticCodes.Code code, DiagnosticLevel level, DiagnosticRole role, String appRef,
                     Supplier<DiagnosticEvent> factory) {
        public EventSpec {
            if (code == null || level == null || role == null || factory == null) {
                throw new IllegalArgumentException("event spec is incomplete");
            }
        }
    }

}
