package com.firesahc.xposed.godmodepro.runtime.execution;

import com.firesahc.xposed.godmodepro.rule.RuleDefinition;
import com.firesahc.xposed.godmodepro.rule.RuleDefinition.Element;
import com.firesahc.xposed.godmodepro.rule.RuleDefinition.WindowSelector;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Compile one snapshot once. Whole-window dismissal supersedes child changes. */
public final class RuleIndex {
    private final Map<WindowSelector, Effects> windows = new HashMap<>();
    private final Set<String> kinds = new HashSet<>();

    public RuleIndex(String packageName, List<String> snapshot) {
        for (String encoded : snapshot) {
            RuleDefinition rule = RuleDefinition.decode(encoded);
            if (!rule.packageName().equals(packageName)) throw new IllegalArgumentException("Wrong app");
            WindowSelector key = rule.window();
            kinds.add(key.kind());
            Effects effects = windows.computeIfAbsent(key, ignored -> new Effects());
            if (rule.closesWindow()) effects.close = true;
            else effects.hidden.add(rule.element());
        }
    }

    public boolean watches(String kind) { return kinds.contains(kind); }
    public Effects effects(WindowSelector window) { return windows.get(window); }

    public static final class Effects {
        private boolean close;
        private final Set<Element> hidden = new HashSet<>();

        public boolean closes() { return close; }
        public boolean hides(Element element) { return !close && hidden.contains(element); }
    }
}
