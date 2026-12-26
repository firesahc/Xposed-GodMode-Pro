package com.firesahc.xposed.godmodepro.diagnostics.core;

import android.util.Log;

import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticCodes;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticEvent;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticLevel;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticRole;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticSink;

import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Process-local diagnostic facade. Platform logging is confined to this fallback adapter. */
public final class DiagnosticRuntime {
    private static final String TAG = "GodModePro";
    private static final AtomicReference<DiagnosticSink> SINK =
            new AtomicReference<>(new FallbackSink());
    private static final AtomicLong SEQUENCE = new AtomicLong();
    private static final String SOURCE = java.util.UUID.randomUUID().toString();
    private static final AtomicLong lastFallback = new AtomicLong();
    private static volatile long detailUntil;
    private static volatile long currentRevision = -1;
    public static boolean detailed() { return detailUntil > 0 && detailUntil > android.os.SystemClock.elapsedRealtime(); }
    public static void detailUntil(long until) { detailUntil = until; }
    public static void revision(long value) { currentRevision = value; }
    private static final String BOOT = Long.toHexString(System.nanoTime());

    private DiagnosticRuntime() {}

    public static void install(DiagnosticSink sink) {
        SINK.set(sink == null ? new FallbackSink() : sink);
    }

    public static DiagnosticSink sink() { return SINK.get(); }

    public static boolean emit(DiagnosticCodes.Code code, DiagnosticLevel level,
                               DiagnosticRole role, String appRef,
                               Consumer<DiagnosticEvent.Builder> fields) {
        if (code == null || level == null || role == null) return false;
        if (level == DiagnosticLevel.DEBUG && !detailed()) return false;
        long nowMs = System.currentTimeMillis();
        long elapsed = System.nanoTime();
        Supplier<DiagnosticEvent> factory = () -> {
            DiagnosticEvent.Builder builder = DiagnosticEvent.builder(code, level, role, SOURCE)
                    .sequence(SEQUENCE.getAndIncrement())
                    .wallTimeMs(nowMs)
                    .elapsedNanos(elapsed)
                    .bootScope(BOOT)
                    .appRef(role == DiagnosticRole.TARGET ? null : appRef);
            long revision = currentRevision;
            if (role == DiagnosticRole.TARGET && revision >= 0) builder.revision(revision);
            if (fields != null) fields.accept(builder);
            var event = builder.build();
            DiagnosticCodes.validate(event);
            return event;
        };
        try { return SINK.get().tryEmit(new DiagnosticSink.EventSpec(code, level, role, appRef, factory)); }
        catch (Throwable failure) {
            fallback("diagnostic emit failed", failure);
            return false;
        }
    }

    public static void failure(DiagnosticCodes.Code code, DiagnosticLevel level,
                               DiagnosticRole role, String appRef, String errorCode,
                               Throwable failure) {
        emit(code, level, role, appRef, builder -> {
            builder.errorCode(errorCode == null ? "UNKNOWN" : errorCode);
        });
    }

    private static void fallback(String message, Throwable failure) {
        long now = System.currentTimeMillis(), last = lastFallback.get();
        if (now - last < 60_000 || !lastFallback.compareAndSet(last, now)) return;
        try { Log.e(TAG, message); } catch (Throwable ignored) { }
    }

    static String fallbackLabel(DiagnosticEvent event) {
        String name = event.code().wireName();
        if (event.code() != DiagnosticCodes.Code.MODULE_INIT || event.role() != DiagnosticRole.TARGET
                || event.errorCode() == null) return name;
        // Direct sink callers can bypass the factory. Only expose validated startup labels.
        try {
            DiagnosticCodes.validate(event);
            return name + " " + event.errorCode();
        } catch (IllegalArgumentException invalid) {
            return name;
        }
    }

    private static final class FallbackSink implements DiagnosticSink {
        @Override public boolean tryEmit(DiagnosticEvent event) {
            if (event != null && event.level().isAtLeast(DiagnosticLevel.WARN))
                fallback(fallbackLabel(event), null);
            return false;
        }

        @Override public boolean tryEmit(DiagnosticSink.EventSpec spec) {
            if (spec == null || !spec.level().isAtLeast(DiagnosticLevel.WARN)) return false;
            try { return tryEmit(spec.factory()); }
            catch (Throwable failure) {
                fallback("diagnostic event rejected", failure);
                return false;
            }
        }

        @Override public boolean tryEmit(Supplier<DiagnosticEvent> factory) {
            if (factory == null) return false;
            try { return tryEmit(factory.get()); }
            catch (Throwable failure) { fallback("diagnostic event rejected", failure); return false; }
        }

    }
}
