package com.firesahc.xposed.godmodepro.diagnostics.core;

import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticEvent;

public final class EventJsonCodec {
    private EventJsonCodec() {}

    public static String encode(DiagnosticEvent event) {
        if (event == null) throw new IllegalArgumentException("event is required");
        StringBuilder out = new StringBuilder(512).append('{' );
        field(out, "schema", Integer.toString(DiagnosticEvent.SCHEMA), false);
        field(out, "event", quote(event.code().wireName()), false);
        field(out, "level", quote(event.level().name()), false);
        field(out, "role", quote(event.role().name()), false);
        field(out, "sourceId", quote(event.sourceId()), false);
        field(out, "seq", Long.toString(event.sequence()), false);
        field(out, "wallMs", Long.toString(event.wallTimeMs()), false);
        field(out, "elapsedNs", Long.toString(event.elapsedNanos()), false);
        optional(out, "bootScope", event.bootScope());
        optional(out, "appRef", event.appRef());
        optional(out, "ruleRef", event.ruleRef());
        optional(out, "traceRef", event.traceRef());
        optional(out, "reason", event.reason());
        optional(out, "outcome", event.outcome());
        optional(out, "authorityId", event.authorityId());
        optionalLong(out, "revision", event.revision());
        optionalLong(out, "windowSeq", event.windowSeq());
        optionalLong(out, "editSeq", event.editSeq());
        optionalLong(out, "count", event.count());
        optionalLong(out, "durationUs", event.durationUs());
        optionalLong(out, "firstNs", event.firstNs());
        optionalLong(out, "lastNs", event.lastNs());
        optional(out, "errorCode", event.errorCode());
        optional(out, "phase", event.phase());
        optional(out, "status", event.status());
        if (!event.frames().isEmpty()) {
            comma(out);
            out.append(quote("frames")).append(':').append('[');
            for (int i = 0; i < event.frames().size(); i++) {
                if (i > 0) out.append(',');
                out.append(quote(event.frames().get(i)));
            }
            out.append(']');
        }
        out.append('}');
        return out.toString();
    }

    private static void field(StringBuilder out, String key, String value, boolean optional) {
        if (optional && value == null) return;
        comma(out);
        out.append(quote(key)).append(':').append(value);
    }

    private static void optional(StringBuilder out, String key, String value) {
        if (value != null) field(out, key, quote(value), true);
    }

    private static void optionalLong(StringBuilder out, String key, Long value) {
        if (value != null) field(out, key, Long.toString(value), true);
    }

    private static void comma(StringBuilder out) {
        if (out.length() > 0 && out.charAt(out.length() - 1) != '{' && out.charAt(out.length() - 1) != ',') out.append(',');
    }

    private static String quote(String value) {
        StringBuilder out = new StringBuilder(value.length() + 2).append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) out.append(String.format("\\u%04x", (int) c));
                    else out.append(c);
                }
            }
        }
        return out.append('"').toString();
    }
}
