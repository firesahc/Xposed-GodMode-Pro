package com.firesahc.xposed.godmodepro.runtime.window;

import android.app.Application;
import android.os.Handler;
import android.os.Looper;

import android.view.View;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticCodes.Code;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticLevel;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticRole;
import com.firesahc.xposed.godmodepro.diagnostics.core.DiagnosticRuntime;
import com.firesahc.xposed.godmodepro.rule.ActiveRules;
import com.firesahc.xposed.godmodepro.rule.Rule;
import com.firesahc.xposed.godmodepro.rule.RuleCodec;
import com.firesahc.xposed.godmodepro.runtime.execution.RuleIndex;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/** The target process owns one main-thread runtime for all its windows. */
public final class WindowRuntime implements WindowRegistry.Events {
    private final WindowRegistry registry;
    private final String packageName;
    private final IdentityHashMap<WindowSession, WindowBinding> bindings = new IdentityHashMap<>();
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
        main.removeCallbacksAndMessages(null);
    }

    public void setListener(Runnable listener) { this.listener = listener; }
    public List<WindowSession> windows() { return registry.windows(); }
    public void onWindowShown(Object owner) { registry.shown(owner); }

    public void setRules(List<String> encodedRules) {
        try {
            rules = new RuleIndex(packageName, encodedRules);
        } catch (IllegalArgumentException malformed) {
            DiagnosticRuntime.emit(Code.SNAPSHOT_REJECTED, DiagnosticLevel.WARN, DiagnosticRole.TARGET, null,
                    b -> b.reason("INVALID_SNAPSHOT"));
            return; // Keep the last validated snapshot.
        }
        for (WindowBinding b : new ArrayList<>(bindings.values())) b.refresh(rules);
    }

    public String title(WindowSession session) {
        WindowTree tree = inspect(session);
        return tree != null && tree.snapshot().complete() ? tree.snapshot().title() : null;
    }

    public ElementSequence<View> elements(WindowSession session) {
        long revision = session.bindingRevision();
        WindowTree tree = inspect(session);
        if (tree == null || !tree.snapshot().complete()) return ElementSequence.incomplete(revision);
        ElementSequence<View> sequence = tree.elements(revision);
        return session.bindingRevision() == revision ? sequence : ElementSequence.incomplete(revision);
    }

    public record Options(Rule.TextCondition text, Rule.TextCondition description,
                          boolean parent, boolean path, boolean all, boolean item,
                          boolean itemRoot, boolean matchType) {
        public Options(Rule.TextCondition text, Rule.TextCondition description,
                       boolean parent, boolean path, boolean all) {
            this(text, description, parent, path, all, false, false, false);
        }
    }
    public record Selection(String draft, int count, boolean itemAvailable,
                            Integer viewType, int targetCount, int ambiguousGroups) {}

    private record Scope(WindowSession session, String draft, View selected, View evidence, Set<View> views,
                         Set<View> witnesses, int count, int ambiguous) {}
    private Scope scope;
    private WeakReference<View> editing = new WeakReference<>(null);
    private java.util.function.Function<View, Integer> itemType;

    public void enableItems(java.util.function.Function<View, Integer> reader) {
        if (ActiveRules.itemLab(packageName)) itemType = reader;
    }

    public void disableItems() {
        itemType = null;
        clearSelection();
        releaseEvidence();
        for (WindowBinding b : bindings.values()) b.disableItems();
    }

    public void beforeItemChange(View root) {
        if (root != null && itemType != null) {
            // A recycled holder can be rebound before it has a parent. In that case no frozen
            // slider in this process can prove that its old coordinates still identify the row.
            View window = root.isAttachedToWindow() ? root.getRootView() : null;
            for (WindowSession session : bindings.keySet())
                if (window == null || session.root() == window) {
                    session.bindingChanged();
                    if (window != null) bindings.get(session).rebind();
                }
        }
        invalidate(root, true);
    }
    public void hostVisibility(View view) {
        for (WindowBinding b : bindings.values()) if (b.moduleWrite(view)) return;
        invalidate(view, false);
    }

    private void invalidate(View root, boolean restore) {
        if (itemType == null || root == null) return;
        java.util.function.Predicate<View> affected = view -> {
            for (View v = view; v != null; v = v.getParent() instanceof View parent ? parent : null)
                if (v == root) return true;
            return false;
        };
        boolean stale = affected.test(editing.get()) || pin != null && affected.test(pin.view)
                || scope != null && (affected.test(scope.evidence) || scope.views.stream().anyMatch(affected)
                || scope.witnesses.stream().anyMatch(affected));
        if (pin != null && affected.test(pin.view)) releaseEvidence();
        if (stale) clearSelection();
        for (WindowBinding b : bindings.values())
            b.invalidate(root, affected, restore, stale && b == preview);
    }
    private record Pin(WindowSession session, View view, Rule.ElementSelector marker) {}
    private Pin pin;

    public boolean currentSelection(View selected, View evidence) {
        return (selected == null || editing.get() == selected)
                && (evidence == null || pin != null && pin.view == evidence);
    }

    public boolean pinEvidence(WindowSession session, View view, Rule.ElementSelector expected) {
        if (expected == null) return false;
        WindowTree tree = inspect(session);
        if (tree == null || !tree.snapshot().complete()) return false;
        int index = tree.index(view);
        if (!RuleCapture.sameMarker(tree.snapshot(), index, expected)) return false;
        pin = new Pin(session, view, expected);
        return true;
    }

    public void releaseEvidence() { pin = null; }

    private boolean currentEvidence(WindowSession session, View view, WindowTree tree, int index) {
        return pin != null && pin.session == session && pin.view == view
                && RuleCapture.sameMarker(tree.snapshot(), index, pin.marker);
    }

    public void clearSelection() { scope = null; editing.clear(); }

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
            if (evidence != null && (index < 1 || !currentEvidence(session, evidence, tree, index))) return null;
            Rule rule = RuleCapture.close(tree.snapshot(), index);
            if (rule == null) return null;
            String draft = RuleCodec.encode(rule);
            scope = new Scope(session, draft, null, evidence, Collections.emptySet(), Collections.emptySet(), 0, 0);
            return draft;
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    public Selection select(WindowSession session, View selected, View evidence, Options options) {
        if (options != null && editing.get() != selected) return null;
        clearSelection();
        editing = new WeakReference<>(selected);
        WindowTree tree = inspect(session);
        if (tree == null || !tree.snapshot().complete() || !packageName.equals(tree.snapshot().packageName())) return null;
        int index = tree.index(selected);
        int marker = tree.index(evidence);
        if (index < 1 || evidence != null && !currentEvidence(session, evidence, tree, marker)) return null;
        try {
            var result = RuleCapture.select(tree.snapshot(), index, marker, options);
            String draft = result.rule() == null ? null : RuleCodec.encode(result.rule());
            if (draft != null) {
                Set<View> views = Collections.newSetFromMap(new IdentityHashMap<>());
                for (int target : result.targets()) views.add(tree.view(target));
                if (views.size() != result.targets().size()) return null;
                Set<View> witnesses = Collections.newSetFromMap(new IdentityHashMap<>());
                if (result.rule().target() == Rule.Target.ITEM_ROOT)
                    for (int i : RuleCapture.targets(RuleCapture.evidenceRule(result.rule()), tree.snapshot()))
                        witnesses.add(tree.view(i));
                scope = new Scope(session, draft, selected, evidence, views, witnesses, result.count(), result.ambiguousGroups());
            }
            int root = RuleCapture.itemRoot(tree.snapshot(), index);
            return new Selection(draft, result.count(), root > 0 && itemType != null,
                    root > 0 ? tree.snapshot().nodes().get(root).viewType() : null,
                    result.targets().size(), result.ambiguousGroups());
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
        var summary = com.firesahc.xposed.godmodepro.runtime.matching.ReferenceMatcher.evaluate(hide, tree.snapshot()).summary();
        if (summary.incomplete() || summary.evidenceCount() != expected.count
                || summary.ambiguousGroups() != expected.ambiguous) return false;
        if (!expected.witnesses.isEmpty()) {
            var hits = RuleCapture.targets(RuleCapture.evidenceRule(hide), tree.snapshot());
            if (hits.size() != expected.witnesses.size()) return false;
            for (int i : hits) if (!expected.witnesses.contains(tree.view(i))) return false;
        }
        List<Integer> targets = summary.targets();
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
                s -> new WindowBinding(s, registry, main, itemType));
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
