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
        WindowSelector w = rule.window();
        if (!exact(w.title()) || w.detail() != null || (w.contains() != null && !basic(w.contains()))
                || (w.title() != null && Rule.placeholder(w.title().value()))) {
            throw new IllegalArgumentException("Unsupported window conditions");
        }
        if (rule instanceof ElementRule r && (r.item() != null || r.cardinality() != Cardinality.UNIQUE
                || !basic(r.element()))) {
            throw new IllegalArgumentException("Unsupported element conditions");
        }
        if (rule instanceof WindowRule && w.title() == null && w.contains().text() != null
                && Rule.placeholder(w.contains().text().value())) {
            throw new IllegalArgumentException("Loading content cannot identify a window");
        }
        return rule;
    }

    private static boolean basic(ElementSelector s) {
        return s.viewClass() != null && (s.resource() != null || s.text() != null)
                && exact(s.text()) && s.description() == null && s.path() == null && s.parentClass() == null;
    }

    private static boolean exact(TextCondition condition) {
        return condition == null || condition.mode() == Mode.EXACT;
    }
}
