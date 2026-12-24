package com.firesahc.xposed.godmodepro.diagnostics.store;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** Small immutable event adapter owned by the store package for P1 tests and local callers. */
public final class DiagnosticEvent {
    private final long generation;
    private final long timestampMillis;
    private final DiagnosticLevel level;
    private final String source;
    private final String event;
    private final Map<String, Object> fields;

    private DiagnosticEvent(Builder builder) {
        if (builder.generation < 0) throw new IllegalArgumentException("generation < 0");
        this.generation = builder.generation;
        this.timestampMillis = builder.timestampMillis;
        this.level = Objects.requireNonNull(builder.level, "level");
        this.source = required(builder.source, "source");
        this.event = required(builder.event, "event");
        this.fields = Map.copyOf(builder.fields);
    }

    public static Builder builder(long generation, long timestampMillis, DiagnosticLevel level,
                                  String source, String event) {
        return new Builder(generation, timestampMillis, level, source, event);
    }

    public long generation() { return generation; }
    public long timestampMillis() { return timestampMillis; }
    public DiagnosticLevel level() { return level; }
    public String source() { return source; }
    public String event() { return event; }
    public Map<String, Object> fields() { return fields; }

    public static DiagnosticEvent fromApi(com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticEvent event,
                                         long generation) {
        Builder builder = builder(generation, event.wallTimeMs(),
                DiagnosticLevel.valueOf(event.level().name()), event.role().name(),
                event.code().wireName());
        if (event.appRef() != null) builder.field("appRef", event.appRef());
        if (event.ruleRef() != null) builder.field("ruleRef", event.ruleRef());
        if (event.traceRef() != null) builder.field("traceRef", event.traceRef());
        if (event.reason() != null) builder.field("reason", event.reason());
        if (event.outcome() != null) builder.field("outcome", event.outcome());
        if (event.authorityId() != null) builder.field("authorityId", event.authorityId());
        if (event.revision() != null) builder.field("revision", event.revision());
        if (event.windowSeq() != null) builder.field("windowSeq", event.windowSeq());
        if (event.editSeq() != null) builder.field("editSeq", event.editSeq());
        if (event.count() != null) builder.field("count", event.count());
        if (event.durationUs() != null) builder.field("durationUs", event.durationUs());
        if (event.errorCode() != null) builder.field("errorCode", event.errorCode());
        if (event.phase() != null) builder.field("phase", event.phase());
        if (event.status() != null) builder.field("status", event.status());
        builder.field("sourceId", event.sourceId()).field("sequence", event.sequence());
        builder.field("schema", 1).field("elapsedNs", event.elapsedNanos())
                .field("receivedMs", System.currentTimeMillis());
        if (event.bootScope() != null) builder.field("bootScope", event.bootScope());
        if (event.firstNs() != null) builder.field("firstNs", event.firstNs());
        if (event.lastNs() != null) builder.field("lastNs", event.lastNs());
        if (!event.frames().isEmpty()) builder.field("frames", String.join(";", event.frames()));
        return builder.build();
    }

    String toJsonLine() {
        StringBuilder json = new StringBuilder(128);
        json.append('{');
        JsonLines.appendString(json, "generation", Long.toString(generation));
        JsonLines.appendNumber(json, "timestamp", timestampMillis);
        JsonLines.appendString(json, "level", level.name());
        JsonLines.appendString(json, "source", source);
        JsonLines.appendString(json, "event", event);
        for (Map.Entry<String, Object> entry : fields.entrySet()) {
            JsonLines.appendValue(json, entry.getKey(), entry.getValue());
        }
        json.append('}').append('\n');
        return json.toString();
    }

    private static String required(String value, String name) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(name + " is blank");
        return value;
    }

    public static final class Builder {
        private final long generation;
        private final long timestampMillis;
        private final DiagnosticLevel level;
        private final String source;
        private final String event;
        private final Map<String, Object> fields = new LinkedHashMap<>();

        private Builder(long generation, long timestampMillis, DiagnosticLevel level,
                        String source, String event) {
            this.generation = generation;
            this.timestampMillis = timestampMillis;
            this.level = level;
            this.source = source;
            this.event = event;
        }

        public Builder field(String name, String value) {
            fields.put(required(name, "field name"), Objects.requireNonNull(value, "value"));
            return this;
        }

        public Builder field(String name, Number value) {
            fields.put(required(name, "field name"), Objects.requireNonNull(value, "value"));
            return this;
        }

        public Builder field(String name, boolean value) {
            fields.put(required(name, "field name"), value);
            return this;
        }

        public DiagnosticEvent build() { return new DiagnosticEvent(this); }
    }
}
