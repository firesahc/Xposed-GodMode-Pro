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

    public String captureWindow(WindowSession session, View evidence) {
        return session != null && session.canClose() ? encode(session, evidence, true, false) : null;
    }

    public String capture(WindowSession session, View element, boolean matchText) {
        return element == null ? null : encode(session, element, false, matchText);
    }

    private WindowTree inspect(WindowSession session) {
        WindowBinding b = bindings.get(session);
        return b == null ? null : b.inspect();
    }

    private String encode(WindowSession session, View selected, boolean whole, boolean matchText) {
        WindowTree tree = inspect(session);
        if (tree == null || !packageName.equals(tree.snapshot().packageName())) return null;
        try {
            int index = tree.index(selected);
            if (selected != null && index < 1) return null;
            Rule rule = RuleCapture.create(tree.snapshot(), index, whole, matchText);
            return rule == null ? null : RuleCodec.encode(rule);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    public boolean validate(WindowSession session, View element, String draft) {
        WindowTree tree = inspect(session);
        if (tree == null) return false;
        Rule rule = ActiveRules.decode(draft);
        if (!packageName.equals(rule.packageName()) || rule.closesWindow() != (element == null)) return false;
        if (rule.closesWindow() && !session.canClose()) return false;
        return RuleCapture.matches(rule, tree.snapshot(), tree.index(element));
    }

    public boolean preview(WindowSession session, View element, String draft) {
        cancelPreview();
        WindowBinding binding = bindings.get(session);
        if (binding == null || !(ActiveRules.decode(draft) instanceof Rule.ElementRule rule)
                || !packageName.equals(rule.packageName()) || !binding.preview(element, rule)) return false;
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
