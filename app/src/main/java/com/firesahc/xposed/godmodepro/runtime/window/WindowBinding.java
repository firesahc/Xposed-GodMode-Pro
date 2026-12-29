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
    boolean tracksVisibility(View view) { return visibility.tracks(view); }
    private WindowRuntime.Items itemType;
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
    private final WindowEffects<View> effects = new WindowEffects<>(visibility, properties, this::safeSize);
    private final Runnable retry = () -> evaluate(false);
    private boolean dirty, contentQueued, closing;
    private long nextScan;
    private RuleIndex rules;

    WindowBinding(WindowSession session, WindowRegistry registry, Handler main,
                  WindowRuntime.Items itemType) {
        this.itemType = itemType;
        this.session = session;
        diagnostics = new WindowDiagnostics(session.id());
        this.main = main;
        this.registry = registry;
    }

    WindowTree inspect() {
        return inspect(true);
    }

    private WindowTree inspect(boolean observeItems) {
        if (!registry.contains(session)) return null;
        try {
            return new WindowTree(session, visibility, properties, observeItems ? itemType : null);
        } catch (RuntimeException ignored) {
            diagnostics.failure(WindowDiagnostics.Failure.INSPECTION_FAILED);
            return null;
        }
    }

    void enableItems(WindowRuntime.Items reader) { itemType = reader; }

    /** The same View and LayoutParams may survive a rebind. Require a live, observed
     * holder for every enclosing RecyclerView, including nested lists. */
    private boolean safeSize(View view) {
        WindowRuntime.Items reader = itemType;
        for (View child = view; child.getParent() instanceof View parent; child = parent) {
            if (parent instanceof android.widget.AdapterView<?>) return false;
            if (reader != null && reader.isRoot(child)) {
                if (reader.viewType(child) == null) return false;
            } else if (recycler(parent.getClass())) {
                // Hook installation failed, or the host loaded a second AndroidX copy.
                return false;
            }
        }
        return reader == itemType;
    }

    private static boolean recycler(Class<?> type) {
        for (; type != null && type != View.class; type = type.getSuperclass())
            if (type.getName().equals("androidx.recyclerview.widget.RecyclerView")) return true;
        return false;
    }

    void disableItems() {
        itemType = null;
        // The next bind may happen before pre-draw, with no further observer callbacks.
        effects.endBinding(view -> !safeSize(view));
        if (previewRule != null && previewRule.item() != null) invalidatePreview();
        // Drop feed targets by re-evaluating without item roots, preserving unrelated rules.
        if (observer != null) {
            dirty = true;
            session.root().postInvalidateOnAnimation();
        }
    }

    void hostVisibility(View view) {
        effects.invalidate(v -> v == view, false);
        diagnostics.effects(visibility, false);
        dirty = true;
    }

    void invalidatePreview() {
        // A same-value host write may not schedule a traversal to restore the other cards.
        if (previewRule != null) session.root().postInvalidateOnAnimation();
        selected = null;
        previewRule = null;
        previewApplied = false;
        dirty = true;
    }

    void endBinding(java.util.function.Predicate<View> affected, boolean stale) {
        if (observer == null) return;
        effects.endBinding(affected);
        diagnostics.effects(visibility, false);
        if (stale) invalidatePreview();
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
            boolean observeItems = current.hasItems() || previewRule != null && previewRule.item() != null;
            WindowTree tree = inspect(observeItems);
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
                    tree = inspect(observeItems);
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
                SystemClock.uptimeMillis(), previewRule == null ? null : previewRule.operation(),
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
        properties.endBinding(view -> true);
        visibility.dispose();
        diagnostics.effects(visibility, true);
        diagnostics.summary();
        diagnostics.resetRules();
    }
}
