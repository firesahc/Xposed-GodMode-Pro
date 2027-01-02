package com.firesahc.xposed.godmodepro.rule;

import com.firesahc.xposed.godmodepro.rule.Rule.*;
import java.util.List;

/** The subset that the installed editor and runtime can both represent. */
public final class ActiveRules {
    private ActiveRules() {}

    public static Rule decode(String row) {
        return validate(RuleCodec.decode(row));
    }

    public static List<Rule> decodeSnapshot(String pkg, List<String> rows) {
        List<Rule> result = RuleCodec.decodeSnapshot(pkg, rows);
        for (Rule rule : result) validate(rule);
        return result;
    }

    public static Rule validate(Rule rule) {
        if (rule instanceof ElementRule r) validate(r.selector());
        return rule;
    }

    public static void validate(ElementTargetSelector selector) {
        ItemScope item = selector.item();
        if (item == null) return;
        ElementSelector list = item.container();
        if (item.rootClass() == null || item.viewType() == null || list.viewClass() == null
                || (list.resource() == null && list.path() == null)) {
            throw new IllegalArgumentException("Missing feed container or card identity");
        }
        if (!selector.conditions().identifiesAnchor()) {
            throw new IllegalArgumentException("Missing card anchor");
        }
    }
}
