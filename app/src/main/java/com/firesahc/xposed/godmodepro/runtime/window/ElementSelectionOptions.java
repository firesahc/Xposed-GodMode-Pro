package com.firesahc.xposed.godmodepro.runtime.window;

import com.firesahc.xposed.godmodepro.rule.Rule.TextCondition;

/** Explicit null means the user chose Ignore. Automatic conditions are local to a scope. */
public record ElementSelectionOptions(TextCondition text, TextCondition description,
                                      boolean parent, boolean path, Mode mode,
                                      boolean explicitText, boolean explicitDescription) {
    public enum Mode { UNIQUE, FEED_ELEMENT, FEED_ROOT }

    public boolean item() { return mode != Mode.UNIQUE; }
    public boolean itemRoot() { return mode == Mode.FEED_ROOT; }

    static ElementSelectionOptions unique(TextCondition automatic) {
        return new ElementSelectionOptions(automatic, null, false, false, Mode.UNIQUE, false, false);
    }

    public ElementSelectionOptions condition(boolean isText, TextCondition value) {
        return new ElementSelectionOptions(isText ? value : text, isText ? description : value,
                parent, path, mode, isText || explicitText, !isText || explicitDescription);
    }

    public ElementSelectionOptions structure(boolean togglePath) {
        return new ElementSelectionOptions(text, description, togglePath ? parent : !parent,
                togglePath ? !path : path, mode, explicitText, explicitDescription);
    }

    ElementSelectionOptions switchTo(Mode next, TextCondition automatic) {
        if (mode == next) return this;
        if (item() && next != Mode.UNIQUE)
            return new ElementSelectionOptions(text, description, parent, path, next, explicitText, explicitDescription);
        TextCondition label = explicitText ? text : null;
        if (next == Mode.UNIQUE && !explicitText && !explicitDescription) label = automatic;
        return new ElementSelectionOptions(label, explicitDescription ? description : null, parent,
                next != Mode.UNIQUE, next, explicitText, explicitDescription);
    }
}
