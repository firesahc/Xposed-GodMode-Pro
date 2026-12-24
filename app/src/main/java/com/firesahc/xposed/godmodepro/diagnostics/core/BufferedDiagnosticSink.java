package com.firesahc.xposed.godmodepro.diagnostics.core;

import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticEvent;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticSink;

import java.util.function.Supplier;

public final class BufferedDiagnosticSink implements DiagnosticSink {
    private final DiagnosticPolicy policy;
    private final BoundedEventBuffer buffer;
    private final java.util.function.LongSupplier nowMs;

    public BufferedDiagnosticSink(DiagnosticPolicy policy, BoundedEventBuffer buffer) {
        this(policy, buffer, System::currentTimeMillis);
    }

    public BufferedDiagnosticSink(DiagnosticPolicy policy, BoundedEventBuffer buffer, java.util.function.LongSupplier nowMs) {
        if (policy == null || buffer == null || nowMs == null) throw new IllegalArgumentException("sink dependencies are required");
        this.policy = policy;
        this.buffer = buffer;
        this.nowMs = nowMs;
    }

    @Override public boolean tryEmit(DiagnosticEvent event) {
        if (event == null || !policy.allows(event.code(), event.level(), event.role(), event.appRef(), nowMs.getAsLong())) return false;
        BoundedEventBuffer.OfferResult result = buffer.offer(event);
        return result == BoundedEventBuffer.OfferResult.ACCEPTED || result == BoundedEventBuffer.OfferResult.EVICTED_LOWER_PRIORITY;
    }

    @Override public boolean tryEmit(EventSpec spec) {
        if (spec == null || !policy.allows(spec.code(), spec.level(), spec.role(), spec.appRef(), nowMs.getAsLong())) return false;
        DiagnosticEvent event = spec.factory().get();
        return tryEmit(event);
    }

    @Override public boolean tryEmit(Supplier<DiagnosticEvent> factory) {
        if (factory == null) return false;
        DiagnosticEvent event = factory.get();
        return tryEmit(event);
    }

    @Override public boolean tryEmitImmediate(CrashSpec crash) {
        if (crash == null) return false;
        DiagnosticEvent event = DiagnosticEvent.builder(
                        com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticCodes.Code.MANAGER_UNCAUGHT,
                        com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticLevel.ERROR,
                        com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticRole.MANAGER,
                        crash.sourceId())
                .wallTimeMs(crash.wallTimeMs()).elapsedNanos(crash.elapsedNanos()).errorCode(crash.errorCode()).build();
        return buffer.offer(event) != BoundedEventBuffer.OfferResult.DROPPED_INCOMING;
    }
}
