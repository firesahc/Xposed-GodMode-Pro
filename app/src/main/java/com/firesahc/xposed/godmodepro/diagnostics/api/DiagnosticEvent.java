package com.firesahc.xposed.godmodepro.diagnostics.api;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class DiagnosticEvent {
    public static final int SCHEMA = 1;
    public static final int MAX_SOURCE_ID = 64;
    public static final int MAX_REF = 128;
    public static final int MAX_TEXT = 96;
    public static final int MAX_FRAMES = 8;

    private final DiagnosticCodes.Code code;
    private final DiagnosticLevel level;
    private final DiagnosticRole role;
    private final String sourceId;
    private final long sequence;
    private final long wallTimeMs;
    private final long elapsedNanos;
    private final String bootScope;
    private final String appRef;
    private final String ruleRef;
    private final String traceRef;
    private final String reason;
    private final String outcome;
    private final String authorityId;
    private final Long revision;
    private final Long windowSeq;
    private final Long editSeq;
    private final Long count;
    private final Long durationUs;
    private final Long firstNs;
    private final Long lastNs;
    private final String errorCode;
    private final String phase;
    private final String status;
    private final List<String> frames;

    private DiagnosticEvent(Builder builder) {
        code = required(builder.code, "code");
        level = required(builder.level, "level");
        role = required(builder.role, "role");
        sourceId = boundedRequired(builder.sourceId, MAX_SOURCE_ID, "sourceId");
        if (builder.sequence < 0) throw new IllegalArgumentException("sequence must be non-negative");
        sequence = builder.sequence;
        if (builder.wallTimeMs < 0 || builder.elapsedNanos < 0) throw new IllegalArgumentException("time must be non-negative");
        wallTimeMs = builder.wallTimeMs;
        elapsedNanos = builder.elapsedNanos;
        bootScope = boundedOptional(builder.bootScope, MAX_REF, "bootScope");
        appRef = boundedOptional(builder.appRef, 255, "appRef");
        ruleRef = boundedOptional(builder.ruleRef, MAX_REF, "ruleRef");
        traceRef = boundedOptional(builder.traceRef, MAX_REF, "traceRef");
        reason = boundedOptional(builder.reason, MAX_TEXT, "reason");
        outcome = boundedOptional(builder.outcome, MAX_TEXT, "outcome");
        authorityId = boundedOptional(builder.authorityId, MAX_REF, "authorityId");
        revision = nonNegative(builder.revision, "revision");
        windowSeq = nonNegative(builder.windowSeq, "windowSeq");
        editSeq = nonNegative(builder.editSeq, "editSeq");
        count = nonNegative(builder.count, "count");
        durationUs = nonNegative(builder.durationUs, "durationUs");
        firstNs = nonNegative(builder.firstNs, "firstNs");
        lastNs = nonNegative(builder.lastNs, "lastNs");
        errorCode = boundedOptional(builder.errorCode, MAX_TEXT, "errorCode");
        phase = boundedOptional(builder.phase, MAX_TEXT, "phase");
        status = boundedOptional(builder.status, MAX_TEXT, "status");
        if (builder.frames.size() > MAX_FRAMES) throw new IllegalArgumentException("too many frames");
        List<String> copy = new ArrayList<>(builder.frames.size());
        for (String frame : builder.frames) copy.add(boundedRequired(frame, MAX_TEXT, "frame"));
        frames = Collections.unmodifiableList(copy);
        if (!level.isAtLeast(code.minimumLevel())) throw new IllegalArgumentException("level is below event minimum");
    }

    public static Builder builder(DiagnosticCodes.Code code, DiagnosticLevel level, DiagnosticRole role, String sourceId) {
        return new Builder(code, level, role, sourceId);
    }

    public DiagnosticCodes.Code code() { return code; }
    public DiagnosticLevel level() { return level; }
    public DiagnosticRole role() { return role; }
    public String sourceId() { return sourceId; }
    public long sequence() { return sequence; }
    public long wallTimeMs() { return wallTimeMs; }
    public long elapsedNanos() { return elapsedNanos; }
    public String bootScope() { return bootScope; }
    public String appRef() { return appRef; }
    public String ruleRef() { return ruleRef; }
    public String traceRef() { return traceRef; }
    public String reason() { return reason; }
    public String outcome() { return outcome; }
    public String authorityId() { return authorityId; }
    public Long revision() { return revision; }
    public Long windowSeq() { return windowSeq; }
    public Long editSeq() { return editSeq; }
    public Long count() { return count; }
    public Long durationUs() { return durationUs; }
    public Long firstNs() { return firstNs; }
    public Long lastNs() { return lastNs; }
    public String errorCode() { return errorCode; }
    public String phase() { return phase; }
    public String status() { return status; }
    public List<String> frames() { return frames; }

    public Builder toBuilder() {
        return withSource(sourceId);
    }

    public Builder withSource(String source) {
        Builder builder = new Builder(code, level, role, source)
                .sequence(sequence).wallTimeMs(wallTimeMs).elapsedNanos(elapsedNanos).bootScope(bootScope)
                .appRef(appRef).ruleRef(ruleRef).traceRef(traceRef).reason(reason).outcome(outcome)
                .authorityId(authorityId).revision(revision).windowSeq(windowSeq).editSeq(editSeq)
                .count(count).durationUs(durationUs).firstNs(firstNs).lastNs(lastNs)
                .errorCode(errorCode).phase(phase).status(status);
        for (String frame : frames) builder.frame(frame);
        return builder;
    }

    private static <T> T required(T value, String name) {
        if (value == null) throw new IllegalArgumentException(name + " is required");
        return value;
    }

    private static String boundedRequired(String value, int max, String name) {
        if (value == null || value.trim().isEmpty() || value.length() > max) throw new IllegalArgumentException("invalid " + name);
        return value;
    }

    private static String boundedOptional(String value, int max, String name) {
        if (value == null) return null;
        if (value.trim().isEmpty() || value.length() > max) throw new IllegalArgumentException("invalid " + name);
        return value;
    }

    private static Long nonNegative(Long value, String name) {
        if (value != null && value < 0) throw new IllegalArgumentException(name + " must be non-negative");
        return value;
    }

    public static final class Builder {
        private final DiagnosticCodes.Code code;
        private final DiagnosticLevel level;
        private final DiagnosticRole role;
        private final String sourceId;
        private long sequence;
        private long wallTimeMs;
        private long elapsedNanos;
        private String bootScope;
        private String appRef;
        private String ruleRef;
        private String traceRef;
        private String reason;
        private String outcome;
        private String authorityId;
        private Long revision;
        private Long windowSeq;
        private Long editSeq;
        private Long count;
        private Long durationUs;
        private Long firstNs;
        private Long lastNs;
        private String errorCode;
        private String phase;
        private String status;
        private final List<String> frames = new ArrayList<>();

        private Builder(DiagnosticCodes.Code code, DiagnosticLevel level, DiagnosticRole role, String sourceId) {
            this.code = code;
            this.level = level;
            this.role = role;
            this.sourceId = sourceId;
        }

        public Builder sequence(long value) { sequence = value; return this; }
        public Builder wallTimeMs(long value) { wallTimeMs = value; return this; }
        public Builder elapsedNanos(long value) { elapsedNanos = value; return this; }
        public Builder bootScope(String value) { bootScope = value; return this; }
        public Builder appRef(String value) { appRef = value; return this; }
        public Builder ruleRef(String value) { ruleRef = value; return this; }
        public Builder traceRef(String value) { traceRef = value; return this; }
        public Builder reason(String value) { reason = value; return this; }
        public Builder outcome(String value) { outcome = value; return this; }
        public Builder authorityId(String value) { authorityId = value; return this; }
        public Builder revision(Long value) { revision = value; return this; }
        public Builder windowSeq(Long value) { windowSeq = value; return this; }
        public Builder editSeq(Long value) { editSeq = value; return this; }
        public Builder count(Long value) { count = value; return this; }
        public Builder durationUs(Long value) { durationUs = value; return this; }
        public Builder firstNs(Long value) { firstNs = value; return this; }
        public Builder lastNs(Long value) { lastNs = value; return this; }
        public Builder errorCode(String value) { errorCode = value; return this; }
        public Builder phase(String value) { phase = value; return this; }
        public Builder status(String value) { status = value; return this; }
        public Builder frame(String value) { frames.add(value); return this; }
        public DiagnosticEvent build() { return new DiagnosticEvent(this); }
    }
}
