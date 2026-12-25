package com.firesahc.xposed.godmodepro.runtime.window;

import com.firesahc.xposed.godmodepro.rule.Rule.TextCondition;

/** Authoring choices used to build an element selector from a window snapshot. */
public record ElementSelectionOptions(TextCondition text, TextCondition description,
                                      boolean parent, boolean path, boolean all,
                                      boolean item, boolean itemRoot, boolean matchType) {
    public ElementSelectionOptions(TextCondition text, TextCondition description,
                                   boolean parent, boolean path, boolean all) {
        this(text, description, parent, path, all, false, false, false);
    }
}
