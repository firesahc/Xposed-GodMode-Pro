package com.firesahc.xposed.godmodepro.runtime.window;

import com.firesahc.xposed.godmodepro.rule.Rule;
import com.firesahc.xposed.godmodepro.rule.Rule.TextCondition;
import com.firesahc.xposed.godmodepro.runtime.observation.WindowSnapshot.Node;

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

    ElementSelectionOptions switchTo(Mode next, Node node, TextCondition automatic) {
        if (mode == next) return this;
        TextCondition label = explicitText ? text : null;
        TextCondition desc = explicitDescription ? description : null;
        if (!explicitText && !explicitDescription) {
            if (next == Mode.UNIQUE) label = automatic;
            if (next == Mode.FEED_ROOT) {
                if (RuleCapture.available(node.text()) != null)
                    label = new TextCondition(Rule.Mode.EXACT, node.text());
                else if (RuleCapture.available(node.description()) != null)
                    desc = new TextCondition(Rule.Mode.EXACT, node.description());
            }
        }
        return new ElementSelectionOptions(label, desc, parent,
                next != Mode.UNIQUE && (!item() || path), next, explicitText, explicitDescription);
    }
}
