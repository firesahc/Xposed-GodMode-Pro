package com.firesahc.xposed.godmodepro.runtime.window;

import android.os.Handler;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewTreeObserver;
import com.firesahc.xposed.godmodepro.diagnostics.core.DiagnosticRuntime;

import com.firesahc.xposed.godmodepro.rule.Rule.ElementRule;
import com.firesahc.xposed.godmodepro.runtime.execution.PropertyLedger;
import com.firesahc.xposed.godmodepro.runtime.execution.RuleIndex;
import com.firesahc.xposed.godmodepro.runtime.execution.VisibilityLedger;
import com.firesahc.xposed.godmodepro.runtime.execution.WindowEffects;

import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/** Observe draws only while a matching kind or an active preview needs this window. */
final class WindowBinding implements ViewTreeObserver.OnPreDrawListener,
        ViewTreeObserver.OnGlobalLayoutListener {
    private View writing;
    boolean moduleWrite(View view) { return writing == view; }
    private java.util.function.Function<View, Integer> itemType;
    private final VisibilityLedger.Access<View> access = new VisibilityLedger.Access<>() {
        @Override public boolean visible(View v) { return v.getVisibility() == View.VISIBLE; }
        @Override public boolean hidden(View v) { return v.getVisibility() == View.GONE; }
        @Override public void setHidden(View v, boolean hidden) {
            write(v, hidden ? View.GONE : View.VISIBLE);
        }
        @Override public boolean hidden(View v, boolean invisible) {
            return v.getVisibility() == (invisible ? View.INVISIBLE : View.GONE);
        }
        @Override public void hide(View v, boolean invisible) {
            write(v, invisible ? View.INVISIBLE : View.GONE);
        }
        private void write(View v, int value) {
            View previous = writing;
            writing = v;
            try { v.setVisibility(value); }
            finally { writing = previous; }
        }
    };
    private final WindowSession session;
    private final WindowDiagnostics diagnostics;
    private final WindowRegistry registry;
    private final Handler main;
    private final VisibilityLedger<View> visibility = new VisibilityLedger<>(access);
    private final Runnable checkContent = () -> {
        contentQueued = false;
        evaluate(false);
    };
    private final Runnable dismiss = this::dismissIfCurrent;
    private ViewTreeObserver observer;
    private Set<View> selected;
    private ElementRule previewRule;
    private boolean previewApplied;
    private final PropertyLedger<View> properties = new PropertyLedger<>(new ViewProperties());
    private final WindowEffects<View> effects = new WindowEffects<>(visibility, properties);
    private final Runnable retry = () -> evaluate(false);
    private boolean dirty, contentQueued, closing;
    private long nextScan;
    private RuleIndex rules;

    WindowBinding(WindowSession session, WindowRegistry registry, Handler main,
                  java.util.function.Function<View, Integer> itemType) {
        this.itemType = itemType;
        this.session = session;
        diagnostics = new WindowDiagnostics(session.id());
        this.main = main;
        this.registry = registry;
    }

    WindowTree inspect() {
        if (!registry.contains(session)) return null;
        try {
            return new WindowTree(session, visibility, properties, itemType);
        } catch (RuntimeException ignored) {
            diagnostics.failure(WindowDiagnostics.Failure.INSPECTION_FAILED);
            return null;
        }
    }

    void disableItems() {
        itemType = null;
        invalidate(null, v -> true, true, true);
    }

    void invalidate(View root, java.util.function.Predicate<View> affected, boolean restore, boolean stale) {
        if (observer == null) return;
        effects.invalidate(restore ? affected : v -> v == root, restore);
        diagnostics.effects(visibility, false);
        if (stale) {
            selected = null;
            previewRule = null;
            previewApplied = false;
        }
        // Binding callbacks run inside the host layout. Wait for its next pre-draw to read the new tree.
        dirty = true;
    }

    void refresh(RuleIndex index) {
        if (rules != index) {
            diagnostics.resetRules();
            effects.clear();
            main.removeCallbacks(retry);
            main.removeCallbacks(dismiss);
            closing = false;
        }
        rules = index;
        if (!registry.contains(session)) return;
        if (!index.watches(session.ruleKind(), session.host()) && selected == null) {
            dispose();
            return;
        }
        if (observer == null || !observer.isAlive()) {
            observer = session.root().getViewTreeObserver();
            observer.addOnGlobalLayoutListener(this);
            observer.addOnPreDrawListener(this);
        }
        evaluate(false);
    }

    boolean preview(Collection<View> expected, ElementRule rule) {
        if (expected == null || expected.isEmpty() || rule == null) return false;
        selected = Collections.newSetFromMap(new IdentityHashMap<>());
        selected.addAll(expected);
        previewRule = rule;
        previewApplied = false;
        refresh(rules);
        if (previewApplied) return true;
        cancelPreview();
        return false;
    }

    boolean isPreviewing(ElementRule rule) {
        if (!previewApplied || rule == null || !rule.equals(previewRule) || selected == null) return false;
        for (View view : selected) if (!effects.applied(view, rule.operation())) return false;
        return true;
    }

    void cancelPreview() {
        previewApplied = false;
        selected = null;
        previewRule = null;
        refresh(rules);
    }

    @Override public void onGlobalLayout() { dirty = true; }

    @Override public boolean onPreDraw() {
        if (closing) return false;
        long now = SystemClock.uptimeMillis();
        if (dirty || now >= nextScan) return !evaluate(false);
        // Text may change without relayout. One trailing check covers the final invalidation.
        if (!contentQueued) contentQueued = main.postAtTime(checkContent, nextScan);
        return true;
    }

    /** Do not dismiss inside a traversal. Recheck attachment and evidence after yielding. */
    private void dismissIfCurrent() {
        closing = false;
        try { evaluate(true); }
        finally {
            if (registry.contains(session)) session.root().invalidate();
        }
    }

    private RuleIndex.Plan match(RuleIndex current, WindowTree tree) {
        if (tree == null) return null;
        boolean detailed = DiagnosticRuntime.detailed();
        long start = System.nanoTime();
        RuleIndex.Detail detail = detailed ? current.evaluateDetailed(tree.snapshot(), previewRule) : null;
        RuleIndex.Plan plan = detail == null ? current.evaluate(tree.snapshot(), previewRule) : detail.plan();
        diagnostics.evaluated(start, detail);
        return plan;
    }

    void rebind() { diagnostics.rebind(); }

    private boolean evaluate(boolean commitClose) {
        if (!registry.contains(session)) return false;
        dirty = false;
        nextScan = SystemClock.uptimeMillis() + 200;
        try {
            RuleIndex current = rules;
            WindowTree tree = inspect();
            if (current != rules || !registry.contains(session)) return false;
            RuleIndex.Plan plan = match(current, tree);
            if (plan != null && plan.closeMatched()) {
                try {
                    if (commitClose) {
                        if (session.dismiss()) return false;
                    } else if (session.canClose()) {
                        if (!closing) closing = main.post(dismiss);
                        if (closing) return true;
                    }
                } catch (RuntimeException ignored) {
                    diagnostics.failure(WindowDiagnostics.Failure.CLOSE_FAILED);
                    // A custom owner can throw or synchronously replace content in dismiss().
                    if (!registry.contains(session) || current != rules) return false;
                    tree = inspect();
                    plan = match(current, tree);
                }
            }
            if (current != rules || !registry.contains(session)) return false;
            if (closing) {
                main.removeCallbacks(dismiss);
                closing = false;
            }
            reconcile(tree, plan);
        } catch (RuntimeException ignored) {
            diagnostics.failure(WindowDiagnostics.Failure.EVALUATION_FAILED);
            // Do not fail a host frame when a custom view refuses an operation.
        }
        return false;
    }

    private void reconcile(WindowTree tree, RuleIndex.Plan plan) {
        main.removeCallbacks(retry);
        WindowEffects.Outcome result = effects.reconcile(plan, index -> tree.view(index), selected,
                view -> view.isAttachedToWindow() && view.getRootView() == session.root(),
                SystemClock.uptimeMillis(), rules, previewRule == null ? null : previewRule.operation(),
                previewRule == null ? "" : previewRule.id());
        diagnostics.effects(visibility, false);
        if (result.deadline() != Long.MAX_VALUE) main.postAtTime(retry, result.deadline());
        previewApplied = result.previewApplied();
        if (!previewApplied) {
            selected = null;
            previewRule = null;
            if (!rules.watches(session.ruleKind(), session.host())) dispose();
        }
    }

    void dispose() {
        selected = null;
        previewRule = null;
        previewApplied = false;
        effects.clear();
        main.removeCallbacks(retry);
        main.removeCallbacks(checkContent);
        main.removeCallbacks(dismiss);
        closing = contentQueued = false;
        if (observer != null && observer.isAlive()) {
            observer.removeOnPreDrawListener(this);
            observer.removeOnGlobalLayoutListener(this);
        }
        observer = null;
        properties.invalidate(view -> true);
        visibility.dispose();
        diagnostics.effects(visibility, true);
        diagnostics.summary();
        diagnostics.resetRules();
    }
}
