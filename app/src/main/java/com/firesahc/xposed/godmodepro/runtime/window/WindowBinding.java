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

import java.util.ArrayList;
import java.util.List;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/** Observe draws only while a matching kind or an active preview needs this window. */
final class WindowBinding implements ViewTreeObserver.OnPreDrawListener,
        ViewTreeObserver.OnGlobalLayoutListener {
    private View writing;
    boolean moduleWrite(View view) { return writing == view; }
    boolean tracksVisibility(View view) { return visibility.tracks(view) || pending.containsKey(view); }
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
        evaluate();
    };
    private final Runnable dismiss = this::dismissIfCurrent;
    private ViewTreeObserver observer;
    private Set<View> selected;
    private ElementRule previewRule;
    private boolean previewApplied;
    private EditSession previewOwner;
    private final PropertyLedger<View> properties = new PropertyLedger<>(new ViewProperties());
    private final WindowEffects<View> effects = new WindowEffects<>(visibility, properties,
            this::safeSize, WindowBinding::hasScrollableAncestor);
    private final Runnable retry = () -> evaluate();
    private boolean dirty, contentQueued;
    private record PendingClose(RuleIndex index, long revision, Set<String> ruleIds) {}
    private PendingClose pendingClose;
    private long nextScan;
    private RuleIndex rules;
    private boolean evaluating, nestedAddition, staleFrameRequested;
    private static final int SCANS_PER_PHASE = 8;
    // Reserve most scans for collapsing rows when layout edits share the same scope.
    private static final int MIXED_LAYOUT_SCANS = 2;
    private int earlyScans, layoutScans, rechecks;
    private record Ticket(RuleIndex index, long revision, List<String> ids, List<View> parents) {
        boolean sameParents(View view) {
            for (View parent : parents) {
                if (view.getParent() != parent) return false;
                view = parent;
            }
            return true;
        }
    }

    // A ticket with no IDs marks an in-flight setter. Nested calls revoke that exact attempt.
    private final IdentityHashMap<View, Ticket> pending = new IdentityHashMap<>();
    private final Runnable expire = pending::clear;

    private void expireTickets() {
        if (!pending.isEmpty()) {
            pending.clear();
            main.removeCallbacks(expire);
        }
    }

    private void remember(View view, RuleIndex index, long revision, List<String> ids) {
        var parents = new ArrayList<View>();
        for (View v = view; v.getParent() instanceof View parent; v = parent) parents.add(parent);
        if (parents.isEmpty() || parents.get(parents.size() - 1) != session.root()) return;
        if (!main.hasCallbacks(expire) && !main.postAtFrontOfQueue(expire)) return;
        pending.put(view, new Ticket(index, revision, ids, parents));
    }

    private boolean observationCurrent(RuleIndex index, long revision) {
        return rules == index && session.bindingRevision() == revision && registry.contains(session)
                && observer != null;
    }

    private boolean current(RuleIndex index, long revision) {
        return !nestedAddition && observationCurrent(index, revision)
                && pendingClose == null && previewRule == null;
    }

    void viewAdded(View child) {
        evaluateEarly(child, false);
    }

    private void evaluateEarly(View child, boolean rebound) {
        if (evaluating) {
            nestedAddition = dirty = true;
            return;
        }
        if (writing != null || observer == null || pendingClose != null || previewRule != null) return;
        nestedAddition = false;
        RuleIndex index = rules;
        long revision = session.bindingRevision();
        evaluating = true;
        try {
            if (earlyScans >= SCANS_PER_PHASE) return;
            if (!rebound) {
                var collapse = index.collapseAnchors(session.ruleKind(), session.host());
                var layout = index.layoutAnchors(session.ruleKind(), session.host());
                boolean allowLayout = collapse.isEmpty() || layoutScans < MIXED_LAYOUT_SCANS;
                var candidate = EarlyElements.candidate(child, collapse, allowLayout ? layout : List.of());
                if (candidate == EarlyElements.Candidate.NONE || !current(index, revision)) return;
                if (candidate == EarlyElements.Candidate.LAYOUT) layoutScans++;
            }
            dirty = true;
            earlyScans++;
            WindowTree tree = inspect(index.hasItems(), index.hasDescendants());
            if (tree == null || !tree.snapshot().complete() || !current(index, revision)) return;
            if (rebound && tree.index(child) < 0) return;
            var plan = index.evaluate(tree.snapshot(), null);
            if (plan.closeMatched()) return;
            var targets = EarlyElements.targets(child, tree, plan);
            Set<View> collapsed = Collections.newSetFromMap(new IdentityHashMap<>());
            for (var entry : targets) {
                // A rebind must not trigger unrelated layout edits or change rule precedence.
                if (rebound && entry.collapses().isEmpty()) continue;
                View target = entry.view();
                if (!current(index, revision)) return;
                if (!EarlyElements.within(target, child, collapsed)) continue;
                var parent = target.getParent();
                // A text watcher may synchronously invalidate other matches in this snapshot.
                boolean success = effects.applyEarly(target, entry.ids(), plan, targets.size() == 1,
                        () -> current(index, revision) && target.isAttachedToWindow()
                                && target.getRootView() == session.root() && target.getParent() == parent
                                && EarlyElements.within(target, child, collapsed));
                if (success && current(index, revision)) {
                    collapsed.add(target);
                    remember(target, index, revision, entry.collapses());
                }
            }
        } catch (RuntimeException unavailable) {
            diagnostics.failure(WindowDiagnostics.Failure.EVALUATION_FAILED);
        } finally {
            evaluating = false;
        }
    }

    WindowBinding(WindowSession session, WindowRegistry registry, Handler main,
                  WindowRuntime.Items itemType) {
        this.itemType = itemType;
        this.session = session;
        diagnostics = new WindowDiagnostics(session.id());
        this.main = main;
        this.registry = registry;
    }

    WindowTree inspect() {
        return inspect(true, true);
    }

    private WindowTree inspect(boolean observeItems, boolean observeLists) {
        if (!registry.contains(session)) return null;
        try {
            return new WindowTree(session, visibility, properties, observeItems ? itemType : null, observeLists || observeItems);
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
            } else if (WindowTree.recyclerView(parent)) {
                // Hook installation failed, or the host loaded a second AndroidX copy.
                return false;
            }
        }
        return reader == itemType;
    }

    static boolean hasScrollableAncestor(View view) {
        for (var ancestor = view.getParent(); ancestor instanceof View parent; ancestor = parent.getParent()) {
            if (parent instanceof android.widget.ScrollView
                    || parent instanceof android.widget.HorizontalScrollView
                    || parent instanceof android.widget.AbsListView
                    || WindowTree.recyclerView(parent)
                    || WindowTree.inherits(parent.getClass(), "androidx.core.widget.NestedScrollView")) return true;
            try {
                if (parent.canScrollVertically(-1) || parent.canScrollVertically(1)
                        || parent.canScrollHorizontally(-1) || parent.canScrollHorizontally(1)) return true;
            } catch (RuntimeException unavailable) {
                return true;
            }
        }
        return false;
    }

    void disableItems() {
        expireTickets();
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

    Runnable beforeVisibility(View view, int value) {
        Ticket ticket = pending.remove(view);
        if (ticket == null || ticket.ids.isEmpty() || value != View.VISIBLE || evaluating) {
            hostVisibility(view);
            return null;
        }
        Ticket attempt = new Ticket(ticket.index, ticket.revision, List.of(), ticket.parents);
        pending.put(view, attempt);
        hostVisibility(view);
        return () -> {
            if (pending.get(view) != attempt) return;
            pending.remove(view);
            recheck(view, ticket);
        };
    }

    private void recheck(View view, Ticket ticket) {
        if (evaluating) return;
        nestedAddition = false;
        if (rechecks >= SCANS_PER_PHASE || !current(ticket.index, ticket.revision)
                || view.getVisibility() != View.VISIBLE || !ticket.sameParents(view)) return;
        evaluating = true;
        try {
            rechecks++;
            WindowTree tree = inspect(ticket.index.hasItems(), ticket.index.hasDescendants());
            if (tree == null || !tree.snapshot().complete()) return;
            var plan = ticket.index.evaluate(tree.snapshot(), null);
            if (plan.closeMatched()) return;
            int position = tree.index(view);
            if (position < 0 || view.getVisibility() != View.VISIBLE) return;
            var target = new EarlyElements.Target(view);
            plan.targets().forEach((id, positions) -> {
                if (positions.contains(position)) target.add(id, plan.operations().get(id));
            });
            if (Collections.disjoint(target.collapses(), ticket.ids)) return;
            effects.applyEarly(view, target.ids(), plan, true,
                    () -> current(ticket.index, ticket.revision) && ticket.sameParents(view)
                            && view.isAttachedToWindow() && view.getRootView() == session.root());
        } catch (RuntimeException unavailable) {
            diagnostics.failure(WindowDiagnostics.Failure.EVALUATION_FAILED);
        } finally {
            evaluating = false;
        }
    }

    void hostVisibility(View view) {
        effects.invalidate(v -> v == view, false);
        diagnostics.effects(visibility, false);
        dirty = true;
    }

    void invalidatePreview() {
        expireTickets();
        // A same-value host write may not schedule a traversal to restore the other cards.
        if (previewRule != null) session.root().postInvalidateOnAnimation();
        selected = null;
        previewRule = null;
        previewOwner = null;
        previewApplied = false;
        dirty = true;
    }

    Runnable endBinding(java.util.function.Predicate<View> affected, boolean stale, View row) {
        expireTickets();
        if (observer == null) return null;
        // Capture before restoration: a host setter can synchronously start a newer binding.
        long revision = session.bindingRevision();
        RuleIndex index = rules;
        WindowRuntime.Items reader = itemType;
        var parent = row == null ? null : row.getParent();
        boolean check = parent != null && reader != null && !stale && !evaluating && writing == null
                && pendingClose == null && previewRule == null && earlyScans < SCANS_PER_PHASE
                && !index.collapseAnchors(session.ruleKind(), session.host()).isEmpty();
        boolean owned = effects.endBinding(affected, check);
        diagnostics.effects(visibility, false);
        if (stale) invalidatePreview();
        dirty = true;
        if (!owned) return null;
        return () -> {
            if (reader != itemType || !row.isAttachedToWindow() || row.getRootView() != session.root()
                    || row.getParent() != parent || !reader.isRoot(row) || reader.viewType(row) == null
                    || !current(index, revision)) return;
            evaluateEarly(row, true);
        };
    }

    void refresh(RuleIndex index) {
        expireTickets();
        if (rules != index) {
            diagnostics.resetRules();
            effects.clear();
            main.removeCallbacks(retry);
            main.removeCallbacks(dismiss);
            pendingClose = null;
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
        evaluate();
    }

    boolean preview(Collection<View> expected, ElementRule rule, EditSession owner) {
        if (expected == null || expected.isEmpty() || rule == null) return false;
        selected = Collections.newSetFromMap(new IdentityHashMap<>());
        selected.addAll(expected);
        previewRule = rule;
        previewOwner = owner;
        previewApplied = false;
        refresh(rules);
        if (previewApplied) return true;
        cancelPreview();
        return false;
    }

    void recheckExpansion() {
        if (!evaluating && previewApplied) evaluate();
    }

    boolean restoring(EditSession owner) { return previewOwner == owner && !previewApplied; }

    boolean isPreviewing(ElementRule rule) {
        if (!previewApplied || rule == null || !rule.equals(previewRule) || selected == null) return false;
        for (View view : selected) if (!effects.applied(view, rule.operation())) return false;
        return true;
    }

    void cancelPreview() {
        previewApplied = false;
        selected = null;
        previewRule = null;
        previewOwner = null;
        refresh(rules);
    }

    @Override public void onGlobalLayout() { expireTickets(); dirty = true; }

    @Override public boolean onPreDraw() {
        expireTickets();
        earlyScans = layoutScans = rechecks = 0;
        if (pendingClose != null) return false;
        long now = SystemClock.uptimeMillis();
        if (dirty || now >= nextScan) return !evaluate(null, true);
        // Text may change without relayout. One trailing check covers the final invalidation.
        if (!contentQueued) contentQueued = main.postAtTime(checkContent, nextScan);
        return true;
    }

    /** Do not dismiss inside a traversal. Recheck attachment and evidence after yielding. */
    private void dismissIfCurrent() {
        PendingClose pending = pendingClose;
        if (pending == null) return;
        pendingClose = null;
        try { evaluate(pending, false); }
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

    // A host getter can synchronously recycle a row even on the window thread.
    private final class Observation {
        final RuleIndex index = rules;
        final long revision = session.bindingRevision();
        final ElementRule preview = previewRule;
        final WindowRuntime.Items reader = itemType;
        final WindowTree tree = inspect(index.hasItems() || preview != null && preview.item() != null,
                index.hasDescendants() || preview != null && preview.hasDescendantConditions());

        boolean current() {
            if (observationCurrent(index, revision) && preview == previewRule && reader == itemType) return true;
            // Do not reconcile a stale snapshot as an empty plan or extend an incomplete retry.
            if (observer != null && registry.contains(session)) {
                dirty = true;
                // Request at most one extra frame per run of stale observations.
                if (!staleFrameRequested) {
                    staleFrameRequested = true;
                    session.root().postInvalidateOnAnimation();
                }
            }
            return false;
        }
    }

    private boolean evaluate() { return evaluate(null, false); }

    private boolean evaluate(PendingClose pending, boolean preDraw) {
        if (!preDraw && previewOwner != null && previewOwner.recovering()) return false;
        if (!registry.contains(session)) return false;
        boolean previous = evaluating;
        evaluating = true;
        dirty = false;
        nextScan = SystemClock.uptimeMillis() + 200;
        try {
            RuleIndex current = rules;
            Observation observation = new Observation();
            if (!observation.current()) return false;
            RuleIndex.Plan plan = match(current, observation.tree);
            if (plan != null && plan.closeMatched()) {
                try {
                    if (pending != null) {
                        if (pending.index == current && pending.revision == observation.revision
                                && plan.confirms(pending.ruleIds) && session.dismiss(observation::current)) return false;
                        // A different rule must obtain its own first observation on the next draw.
                        dirty = true;
                    } else if (session.canClose() && observation.current()) {
                        if (pendingClose == null && main.post(dismiss))
                            pendingClose = new PendingClose(current, observation.revision, plan.closeRuleIds());
                        if (pendingClose != null) return true;
                    }
                } catch (RuntimeException ignored) {
                    diagnostics.failure(WindowDiagnostics.Failure.CLOSE_FAILED);
                    // A custom owner can throw or synchronously replace content in dismiss().
                    if (!registry.contains(session) || current != rules || observer == null) return false;
                    observation = new Observation();
                    if (!observation.current()) return false;
                    plan = match(current, observation.tree);
                }
            }
            if (!observation.current()) return false;
            if (pendingClose != null) {
                main.removeCallbacks(dismiss);
                pendingClose = null;
            }
            staleFrameRequested = false;
            reconcile(observation, plan);
        } catch (RuntimeException ignored) {
            if (previewOwner != null && previewOwner.recovering()) {
                previewOwner.finishRecovery(this, null, null);
                invalidatePreview();
            }
            diagnostics.failure(WindowDiagnostics.Failure.EVALUATION_FAILED);
            // Do not fail a host frame when a custom view refuses an operation.
        } finally {
            evaluating = previous;
        }
        return false;
    }

    private void reconcile(Observation observation, RuleIndex.Plan plan) {
        WindowTree tree = observation.tree;
        EditSession owner = previewOwner;
        boolean restoring = owner != null && owner.recovering();
        boolean expanded = owner != null && !restoring && previewApplied && plan != null
                && plan.previewTargets().size() > selected.size() && isPreviewing(previewRule)
                && owner.expanded(this, tree, plan);
        if (!observation.current()) return;
        main.removeCallbacks(retry);
        WindowEffects.Outcome result = effects.reconcile(plan, index -> tree.view(index), restoring ? null : selected,
                view -> view.isAttachedToWindow() && view.getRootView() == session.root(),
                SystemClock.uptimeMillis(), previewRule == null ? null : previewRule.operation(),
                previewRule == null ? "" : previewRule.id());
        diagnostics.effects(visibility, false);
        if (result.deadline() != Long.MAX_VALUE) main.postAtTime(retry, result.deadline());
        if (owner != previewOwner) return;
        previewApplied = result.previewApplied();
        if (!previewApplied) {
            // Keep the existing observer for one pass with the same selector and no temporary writes.
            if (expanded && owner.beginRecovery(this)) {
                dirty = true;
                session.root().postInvalidateOnAnimation();
                return;
            }
            if (restoring) owner.finishRecovery(this, tree, plan);
            selected = null;
            previewRule = null;
            previewOwner = null;
            if (!rules.watches(session.ruleKind(), session.host())) dispose();
        }
    }

    void dispose() {
        expireTickets();
        selected = null;
        previewRule = null;
        previewOwner = null;
        previewApplied = false;
        effects.clear();
        main.removeCallbacks(retry);
        main.removeCallbacks(checkContent);
        main.removeCallbacks(dismiss);
        pendingClose = null;
        contentQueued = staleFrameRequested = false;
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
