package com.firesahc.xposed.godmodepro.rule;

import com.firesahc.xposed.godmodepro.rule.Rule.*;
import java.util.List;

/** The subset that the installed editor and runtime can both represent. */
public final class ActiveRules {
    private ActiveRules() {}

    /** Pending device verification of holder lifecycle and host visibility writes. */
    public static boolean itemLab(String pkg) {
        return com.firesahc.xposed.godmodepro.BuildConfig.DEBUG
                && "com.firesahc.xposed.godmodepro.testtarget".equals(pkg);
    }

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
        if (rule instanceof ElementRule r) validate(r.packageName(), r.selector());
        else {
            validateWindow(w);
            if (w.contains() != null
                    && (placeholder(w.contains().text()) || placeholder(w.contains().description()))) {
                throw new IllegalArgumentException("Loading content cannot identify a window");
            }
        }
        return rule;
    }

    public static void validate(String packageName, ElementTargetSelector selector) {
        validateWindow(selector.window());
        if (selector.item() != null && !itemLab(packageName)) {
            throw new IllegalArgumentException("Unsupported element conditions");
        }
    }

    private static void validateWindow(WindowSelector w) {
        if (!exact(w.title()) || w.detail() != null
                || (w.title() != null && Rule.placeholder(w.title().value()))) {
            throw new IllegalArgumentException("Unsupported window conditions");
        }
    }

    private static boolean placeholder(TextCondition condition) {
        return condition != null && Rule.placeholder(condition.value());
    }

    private static boolean exact(TextCondition condition) {
        return condition == null || condition.mode() == Mode.EXACT;
    }
}
