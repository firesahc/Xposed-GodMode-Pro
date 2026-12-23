package com.firesahc.xposed.godmodepro.runtime.editor;

import com.firesahc.xposed.godmodepro.runtime.observation.WindowSnapshot.Node;

/** Observed fields are independent of enabled conditions, including during a slider gesture. */
record ElementInfo(String viewClass, String resource, String text, String description) {
    static ElementInfo from(Node node) {
        if (node == null) return new ElementInfo(null, null, null, null);
        return new ElementInfo(available(node.viewClass()), available(node.resource()),
                available(node.text()), available(node.description()));
    }

    private static String available(String value) {
        return value == null || value.isEmpty() ? null : value;
    }

    String summary() {
        StringBuilder result = new StringBuilder();
        if (viewClass != null) result.append(viewClass.substring(viewClass.lastIndexOf('.') + 1));
        if (resource != null) append(result, resource.substring(resource.lastIndexOf('/') + 1));
        if (text != null) append(result, text);
        if (description != null && !description.equals(text)) append(result, description);
        return result.toString();
    }

    private static void append(StringBuilder result, String value) {
        if (result.length() > 0) result.append(" · ");
        result.append(value);
    }
}
