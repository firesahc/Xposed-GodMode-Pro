package com.firesahc.xposed.godmodepro.runtime.window;

import android.app.Application;
import android.os.Handler;
import android.os.Looper;

import android.view.View;
import com.firesahc.xposed.godmodepro.rule.ActiveRules;
import com.firesahc.xposed.godmodepro.rule.Rule;
import com.firesahc.xposed.godmodepro.rule.RuleCodec;
import com.firesahc.xposed.godmodepro.runtime.execution.RuleIndex;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;

/** The target process owns one main-thread runtime for all its windows. */
public final class WindowRuntime implements WindowRegistry.Events {
    private final WindowRegistry registry;
    private final String packageName;
    private final IdentityHashMap<WindowSession, WindowBinding> bindings = new IdentityHashMap<>();
    private final Set<View> excluded = Collections.newSetFromMap(new WeakHashMap<>());
    private RuleIndex rules;
    private WindowBinding preview;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Runnable listener;
    private final Runnable notifyWindows = () -> {
        if (listener != null) listener.run();
    };

    public WindowRuntime(Application application) {
        packageName = application.getPackageName();
        rules = new RuleIndex(packageName, Collections.emptyList());
        registry = new WindowRegistry(application, this);
    }

    public void start() { registry.start(); }

    public void stop() {
        clearSelection();
        releaseEvidence();
        listener = null;
        registry.stop();
        excluded.clear();
        main.removeCallbacksAndMessages(null);
    }

    public void setListener(Runnable listener) { this.listener = listener; }
    public List<WindowSession> windows() { return registry.windows(); }
    public void onWindowShown(Object owner) { registry.shown(owner); }


    public void exclude(View overlay) { excluded.add(overlay); }

    public void setRules(List<String> encodedRules) {
        try {
            rules = new RuleIndex(packageName, encodedRules);
        } catch (IllegalArgumentException malformed) {
            return; // Keep the last validated snapshot.
        }
        for (WindowBinding b : new ArrayList<>(bindings.values())) b.refresh(rules);
    }

    public List<View> elements(WindowSession session) {
        WindowBinding binding = bindings.get(session);
        WindowTree tree = binding == null ? null : binding.inspect();
        return tree == null ? Collections.emptyList() : tree.elements();
    }

    public record Options(Rule.TextCondition text, Rule.TextCondition description,
                          boolean parent, boolean path, boolean all) {}
    public record Selection(String draft, int count, String text, String description) {}

    private record Scope(WindowSession session, String draft, View selected, View evidence, Set<View> views) {}
    private Scope scope;
    private record Pin(WindowSession session, View view, Rule.ElementSelector marker) {}
    private Pin pin;

    public boolean pinEvidence(WindowSession session, View view) {
        WindowTree tree = inspect(session);
        if (tree == null || !tree.snapshot().complete()) return false;
        int index = tree.index(view);
        if (index < 1) return false;
        try {
            pin = new Pin(session, view, RuleCapture.marker(tree.snapshot().nodes().get(index)));
            return true;
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    public void releaseEvidence() { pin = null; }

    private boolean currentEvidence(WindowSession session, View view, WindowTree tree, int index) {
        return pin != null && pin.session == session && pin.view == view
                && RuleCapture.sameMarker(tree.snapshot(), index, pin.marker);
    }

    public void clearSelection() { scope = null; }

    private WindowTree inspect(WindowSession session) {
        WindowBinding b = bindings.get(session);
        return b == null ? null : b.inspect();
    }

    public String captureWindow(WindowSession session, View evidence) {
        clearSelection();
        if (session == null || !session.canClose()) return null;
        WindowTree tree = inspect(session);
        if (tree == null || !packageName.equals(tree.snapshot().packageName())) return null;
        try {
            int index = tree.index(evidence);
            if (evidence != null && (index < 1 || pin != null && !currentEvidence(session, evidence, tree, index))) return null;
            Rule rule = RuleCapture.close(tree.snapshot(), index);
            if (rule == null) return null;
            String draft = RuleCodec.encode(rule);
            scope = new Scope(session, draft, null, evidence, Collections.emptySet());
            return draft;
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    public Selection select(WindowSession session, View selected, View evidence, Options options) {
        clearSelection();
        WindowTree tree = inspect(session);
        if (tree == null || !tree.snapshot().complete() || !packageName.equals(tree.snapshot().packageName())) return null;
        int index = tree.index(selected);
        int marker = tree.index(evidence);
        if (index < 1 || evidence != null && !currentEvidence(session, evidence, tree, marker)) return null;
        var node = tree.snapshot().nodes().get(index);
        try {
            var result = RuleCapture.select(tree.snapshot(), index, marker, options);
            String draft = result.rule() == null ? null : RuleCodec.encode(result.rule());
            if (draft != null) {
                Set<View> views = Collections.newSetFromMap(new IdentityHashMap<>());
                for (int target : result.targets()) views.add(tree.view(target));
                if (views.size() != result.targets().size()) return null;
                scope = new Scope(session, draft, selected, evidence, views);
            }
            return new Selection(draft, result.count(), RuleCapture.available(node.text()),
                    RuleCapture.available(node.description()));
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    public boolean validate(WindowSession session, View element, String draft) {
        Scope expected = scope;
        if (expected == null || expected.session != session || expected.selected != element
                || !expected.draft.equals(draft)) return false;
        WindowTree tree = inspect(session);
        if (tree == null || !tree.snapshot().complete()) return false;
        Rule rule = ActiveRules.decode(draft);
        if (expected.evidence != null && !RuleCapture.sameMarker(tree.snapshot(), tree.index(expected.evidence),
                rule.window().contains())) return false;
        if (rule instanceof Rule.WindowRule) return session.canClose() && RuleCapture.matches(rule, tree.snapshot(), -1);
        Rule.ElementRule hide = (Rule.ElementRule) rule;
        if (preview != null && !preview.isPreviewing(hide)) return false;
        List<Integer> targets = RuleCapture.targets(hide, tree.snapshot());
        if (targets.size() != expected.views.size()) return false;
        for (int index : targets) if (!expected.views.contains(tree.view(index))) return false;
        return scope == expected;
    }

    public boolean preview(WindowSession session, View element, String draft) {
        cancelPreview();
        WindowBinding binding = bindings.get(session);
        if (binding == null || element == null || !validate(session, element, draft)
                || !(ActiveRules.decode(draft) instanceof Rule.ElementRule rule)
                || !binding.preview(scope.views, rule)) return false;
        preview = binding;
        return true;
    }

    public void cancelPreview() {
        WindowBinding old = preview;
        preview = null;
        if (old != null) old.cancelPreview();
    }

    @Override public void changed(WindowSession session) {
        WindowBinding b = bindings.computeIfAbsent(session,
                s -> new WindowBinding(s, registry, excluded, main));
        b.refresh(rules);
        signal();
    }

    @Override public void detached(WindowSession session) {
        if (pin != null && pin.session == session) releaseEvidence();
        if (scope != null && scope.session == session) clearSelection();
        WindowBinding b = bindings.remove(session);
        if (b != null) {
            if (preview == b) preview = null;
            b.dispose();
        }
        signal();
    }

    private void signal() {
        if (listener != null && !main.hasCallbacks(notifyWindows)) main.post(notifyWindows);
    }
}
