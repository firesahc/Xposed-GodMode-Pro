package com.firesahc.xposed.godmodepro.ipc;

import com.firesahc.xposed.godmodepro.rule.Rule;
import java.util.UUID;

/** V12 target wire format. Parsed identity is evidence, never authorization. */
public record EditorCommand(String action, long version, int position, String selectionId,
                            String mode, String value) {
    public static String coordinate(String action, long version, int position) {
        return action + ":" + version + ":" + position;
    }

    public static String selected(String action, String id, String mode, String value) {
        return action + ":" + id + ":" + mode + (value == null ? "" : ":" + value);
    }

    public boolean matches(String id, String currentMode) {
        return selectionId != null && selectionId.equals(id) && mode.equals(currentMode);
    }

    public boolean rangePreview() {
        return "previewRange".equals(action) || PreviewPixels.RANGE.equals(action);
    }

    /** Preserve the selection and one-shot ticket when the manager requests pixels. */
    public static String withPreviewImage(String wire) {
        if ("preview".equals(wire)) return PreviewPixels.PREVIEW;
        EditorCommand command = parse(wire);
        if (!"previewRange".equals(command.action)) throw new IllegalArgumentException();
        return selected(PreviewPixels.RANGE, command.selectionId, command.mode, command.value);
    }

    public boolean allowedWithoutFocus() {
        return switch (action) {
            case "status", "condition", "scope:set", "evidenceCondition", "op:set", "op:pick", "cancelPreview" -> true;
            default -> false;
        };
    }

    static boolean modeValid(String mode) {
        return "UNIQUE".equals(mode) || "FEED_ELEMENT".equals(mode) || "FEED_ROOT".equals(mode);
    }

    static String id(String value) {
        if (!UUID.fromString(value).toString().equals(value)) throw new IllegalArgumentException();
        return value;
    }

    public record Condition(String field, Rule.TextCondition text) {
        public static Condition parse(String value) {
            if ("parent".equals(value) || "path".equals(value)) return new Condition(value, null);
            String[] parts = value.split(":", 3);
            if (parts.length != 3 || !("text".equals(parts[0]) || "description".equals(parts[0])))
                throw new IllegalArgumentException("Invalid condition");
            if ("IGNORE".equals(parts[1]) && parts[2].isEmpty()) return new Condition(parts[0], null);
            return new Condition(parts[0], new Rule.TextCondition(Rule.Mode.valueOf(parts[1]), parts[2]));
        }
    }

    public static EditorCommand parse(String wire) {
        if (wire == null) throw new IllegalArgumentException();
        int colon = wire.indexOf(':');
        String name = colon < 0 ? wire : wire.substring(0, colon);
        switch (name) {
            case "status", "reset", "windowPrev", "windowNext", "back", "prev", "next",
                    "whole", "enterElements", "preview",
                    "cancelPreview", "capture", PreviewPixels.PREVIEW, PreviewPixels.CAPTURE -> {
                if (colon < 0) return new EditorCommand(name, 0, -1, null, null, null);
            }
            case "beginEvidence", "clearEvidence" -> {
                if (colon < 0 || colon + 2 != wire.length()) break;
                int slot = wire.charAt(colon + 1) - '0';
                if (slot < 0 || slot >= Rule.WindowSelector.MAX_FEATURES) break;
                return new EditorCommand(name, 0, slot, null, null, null);
            }
            case "previewRange", PreviewPixels.RANGE -> {
                String[] parts = wire.split(":", 4);
                if (parts.length != 4 || !"FEED_ROOT".equals(parts[2])) break;
                return new EditorCommand(name, 0, -1, id(parts[1]), parts[2], id(parts[3]));
            }
            case "resumePick" -> {
                if (colon >= 0) return new EditorCommand(name, 0, -1, null, null, id(wire.substring(colon + 1)));
            }
            case "seek", "finish", "cancelEvidence", "confirmEvidence", "beginDescendant",
                    "clearDescendant", "evidenceCondition" -> {
                String[] parts = wire.split(":", 4);
                boolean condition = name.equals("evidenceCondition");
                if (parts.length != (condition ? 4 : 3) || condition && parts[3].isEmpty()) break;
                long version = Long.parseLong(parts[1]);
                int position = Integer.parseInt(parts[2]);
                if (version < 0 || position < (name.equals("cancelEvidence") ? -1 : 0)) break;
                return new EditorCommand(name, version, position, null, null, condition ? parts[3] : null);
            }
            case "condition", "scope", "op" -> {
                if (!name.equals("condition")) {
                    int second = wire.indexOf(':', colon + 1);
                    if (second < 0) break;
                    name = wire.substring(0, second);
                    if (!name.equals("op:set") && !name.equals("scope:set") && !name.equals("op:pick")) break;
                    colon = second;
                }
                String[] parts = wire.substring(colon + 1).split(":", 3);
                boolean pick = name.equals("op:pick");
                if (parts.length != (pick ? 2 : 3) || !modeValid(parts[1]) || !pick && parts[2].isEmpty()) break;
                if (name.equals("scope:set") && !modeValid(parts[2])) break;
                return new EditorCommand(name, 0, -1, id(parts[0]), parts[1], pick ? null : parts[2]);
            }
        }
        throw new IllegalArgumentException("Invalid editor command");
    }
}
