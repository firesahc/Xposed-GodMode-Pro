package com.firesahc.xposed.godmodepro.diagnostics.store;

import java.util.Locale;

final class JsonLines {
    private JsonLines() {}

    static void appendString(StringBuilder json, String key, String value) {
        separator(json);
        quote(json, key);
        json.append(':');
        quote(json, value);
    }

    static void appendNumber(StringBuilder json, String key, long value) {
        separator(json);
        quote(json, key);
        json.append(':').append(value);
    }

    static void appendValue(StringBuilder json, String key, Object value) {
        separator(json);
        quote(json, key);
        json.append(':');
        if (value instanceof String) quote(json, (String) value);
        else if (value instanceof Boolean || value instanceof Integer || value instanceof Long
                || value instanceof Short || value instanceof Byte) json.append(value);
        else if (value instanceof Float || value instanceof Double) {
            double number = ((Number) value).doubleValue();
            if (!Double.isFinite(number)) json.append("null");
            else json.append(String.format(Locale.ROOT, "%.6f", number));
        } else if (value instanceof Number) json.append(value);
        else quote(json, String.valueOf(value));
    }

    private static void separator(StringBuilder json) {
        if (json.length() > 1 && json.charAt(json.length() - 1) != '{') json.append(',');
    }

    private static void quote(StringBuilder json, String value) {
        json.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> json.append("\\\"");
                case '\\' -> json.append("\\\\");
                case '\n' -> json.append("\\n");
                case '\r' -> json.append("\\r");
                case '\t' -> json.append("\\t");
                default -> {
                    if (c < 0x20) json.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    else json.append(c);
                }
            }
        }
        json.append('"');
    }
}
