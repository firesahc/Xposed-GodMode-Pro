package com.firesahc.xposed.godmodepro.runtime.window;

import android.os.Handler;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewTreeObserver;

import com.firesahc.xposed.godmodepro.rule.RuleDefinition.Element;
import com.firesahc.xposed.godmodepro.runtime.execution.RuleIndex;
import com.firesahc.xposed.godmodepro.runtime.execution.VisibilityLedger;

import java.util.Collections;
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
    private Element previewKey;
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
        rules = index;
        if (!registry.contains(session)) return;
        if (!index.watches(session.kind().name()) && selected == null) {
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

    boolean preview(View view) {
        WindowTree tree = inspect();
        if (tree == null || tree.key(view) == null) return false;
        selected = view;
        previewKey = tree.key(view);
        refresh(rules);
        if (visibility.owns(view)) return true;
        cancelPreview();
        return false;
    }

    void cancelPreview() {
        selected = null;
        previewKey = null;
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
            WindowTree tree = inspect();
            if (tree == null) return false;
            RuleIndex.Effects effects = rules.effects(tree.selector(session));
            if (effects != null && effects.closes() && session.canClose()) {
                if (commitClose) session.dismiss();
                else if (!closing) closing = main.post(dismiss);
                return closing;
            }
            Set<View> hidden = Collections.newSetFromMap(new IdentityHashMap<>());
            if (effects != null) {
                for (View v : tree.elements()) {
                    Element key = tree.key(v);
                    if (key != null && effects.hides(key)) hidden.add(v);
                }
            }
            if (selected != null && previewKey.equals(tree.key(selected))) hidden.add(selected);
            visibility.reconcile(hidden);
        } catch (RuntimeException ignored) {
            // Do not fail a host frame when a custom view refuses an operation.
        }
        return false;
    }

    void dispose() {
        main.removeCallbacks(checkContent);
        main.removeCallbacks(dismiss);
        closing = contentQueued = false;
        if (observer != null && observer.isAlive()) {
            observer.removeOnPreDrawListener(this);
            observer.removeOnGlobalLayoutListener(this);
        }
        observer = null;
        try { visibility.reconcile(Collections.emptySet()); }
        catch (RuntimeException ignored) { /* Host teardown is best effort. */ }
    }
}
