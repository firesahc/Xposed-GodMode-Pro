package com.firesahc.xposed.godmodepro.runtime.window;

import android.os.Handler;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewTreeObserver;

import com.firesahc.xposed.godmodepro.rule.Rule.ElementRule;
import com.firesahc.xposed.godmodepro.runtime.matching.ObservationRetry;
import com.firesahc.xposed.godmodepro.runtime.execution.RuleIndex;
import com.firesahc.xposed.godmodepro.runtime.execution.VisibilityLedger;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.IdentityHashMap;
import java.util.Set;

/** Observe draws only while a matching kind or an active preview needs this window. */
final class WindowBinding implements ViewTreeObserver.OnPreDrawListener,
        ViewTreeObserver.OnGlobalLayoutListener {
    private static final VisibilityLedger.Access<View> ACCESS = new VisibilityLedger.Access<>() {
        @Override public boolean visible(View v) { return v.getVisibility() == View.VISIBLE; }
        @Override public boolean hidden(View v) { return v.getVisibility() == View.GONE; }
        @Override public void setHidden(View v, boolean hidden) {
            v.setVisibility(hidden ? View.GONE : View.VISIBLE);
        }
    };
    private final WindowSession session;
    private final WindowRegistry registry;
    private final Handler main;
    private final Set<View> excluded;
    private final VisibilityLedger<View> visibility = new VisibilityLedger<>(ACCESS);
    private final Runnable checkContent = () -> {
        contentQueued = false;
        evaluate(false);
    };
    private final Runnable dismiss = this::dismissIfCurrent;
    private ViewTreeObserver observer;
    private View selected;
    private ElementRule previewRule;
    private boolean previewApplied;
    private record Held(View view, ObservationRetry retry) {}
    private final Map<String, Held> held = new HashMap<>();
    private final Runnable retry = () -> evaluate(false);
    private boolean dirty, contentQueued, closing;
    private long nextScan;
    private RuleIndex rules;

    WindowBinding(WindowSession session, WindowRegistry registry, Set<View> excluded, Handler main) {
        this.session = session;
        this.main = main;
        this.excluded = excluded;
        this.registry = registry;
    }

    WindowTree inspect() {
        if (!registry.contains(session)) return null;
        try {
            return new WindowTree(session, excluded, visibility);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    void refresh(RuleIndex index) {
        if (rules != index) {
            held.clear();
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

    boolean preview(View view, ElementRule rule) {
        if (view == null || rule == null) return false;
        selected = view;
        previewRule = rule;
        previewApplied = false;
        refresh(rules);
        if (previewApplied) return true;
        cancelPreview();
        return false;
    }

    void cancelPreview() {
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

    private boolean evaluate(boolean commitClose) {
        if (!registry.contains(session)) return false;
        dirty = false;
        nextScan = SystemClock.uptimeMillis() + 200;
        try {
            RuleIndex current = rules;
            WindowTree tree = inspect();
            if (current != rules || !registry.contains(session)) return false;
            RuleIndex.Plan plan = tree == null ? null : current.evaluate(tree.snapshot(), previewRule);
            if (plan != null && plan.closeMatched()) {
                try {
                    if (commitClose) {
                        if (session.dismiss()) return false;
                    } else if (session.canClose()) {
                        if (!closing) closing = main.post(dismiss);
                        if (closing) return true;
                    }
                } catch (RuntimeException ignored) {
                    // A custom owner can throw or synchronously replace content in dismiss().
                    if (!registry.contains(session) || current != rules) return false;
                    tree = inspect();
                    plan = tree == null ? null : current.evaluate(tree.snapshot(), previewRule);
                }
            }
            if (current != rules || !registry.contains(session)) return false;
            if (closing) {
                main.removeCallbacks(dismiss);
                closing = false;
            }
            reconcile(tree, plan);
        } catch (RuntimeException ignored) {
            // Do not fail a host frame when a custom view refuses an operation.
        }
        return false;
    }

    private void reconcile(WindowTree tree, RuleIndex.Plan plan) {
        main.removeCallbacks(retry);
        long now = SystemClock.uptimeMillis();
        long deadline = Long.MAX_VALUE;
        Set<View> wanted = Collections.newSetFromMap(new IdentityHashMap<>());
        Map<String, Held> next = new HashMap<>();
        for (Map.Entry<String, Held> entry : held.entrySet()) {
            if (plan != null && !plan.incomplete().contains(entry.getKey())) continue;
            Held previous = entry.getValue();
            View view = previous.view();
            if (!view.isAttachedToWindow() || view.getRootView() != session.root()) continue;
            if (previous.retry().incomplete(now, true, visibility.owns(view))
                    != ObservationRetry.Decision.HOLD_UNTIL_DEADLINE) continue;
            deadline = Math.min(deadline, previous.retry().deadline());
            next.put(entry.getKey(), previous);
            wanted.add(view);
        }
        if (deadline != Long.MAX_VALUE) main.postAtTime(retry, deadline);
        if (plan != null) {
            plan.targets().forEach((id, index) -> {
                View view = tree.view(index);
                wanted.add(view);
                next.put(id, new Held(view, new ObservationRetry()));
            });
        }
        boolean previewMatches = plan != null && plan.previewTarget() != null
                && tree.view(plan.previewTarget()) == selected;
        if (previewMatches) wanted.add(selected);
        visibility.reconcile(wanted);
        held.clear();
        next.forEach((id, value) -> {
            if (visibility.owns(value.view())) held.put(id, value);
        });
        previewApplied = previewMatches && visibility.owns(selected);
    }

    void dispose() {
        selected = null;
        previewRule = null;
        previewApplied = false;
        held.clear();
        main.removeCallbacks(retry);
        main.removeCallbacks(checkContent);
        main.removeCallbacks(dismiss);
        closing = contentQueued = false;
        if (observer != null && observer.isAlive()) {
            observer.removeOnPreDrawListener(this);
            observer.removeOnGlobalLayoutListener(this);
        }
        observer = null;
        visibility.dispose();
    }
}
