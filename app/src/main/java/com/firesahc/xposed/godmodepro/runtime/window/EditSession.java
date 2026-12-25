package com.firesahc.xposed.godmodepro.runtime.window;

import android.view.View;

import com.firesahc.xposed.godmodepro.preview.CapturedPreview;
import com.firesahc.xposed.godmodepro.rule.ActiveRules;
import com.firesahc.xposed.godmodepro.rule.Rule;
import com.firesahc.xposed.godmodepro.rule.RuleCodec;
import com.firesahc.xposed.godmodepro.runtime.matching.ReferenceMatcher;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Target-main-thread authoring state. The editor owns navigation, the binding owns actual
 * effects. Only this session can change the selected instances, draft and preview request.
 */
public final class EditSession implements View.OnAttachStateChangeListener {
    public record Selection(int count, boolean itemAvailable, Integer viewType,
                            int targetCount, int ambiguousGroups) {}
    private record Scope(Rule rule, String encoded, Set<View> views, Set<View> witnesses) {}

    private final WindowRuntime runtime;
    private WindowSession window;
    private View selected, evidence;
    private Rule.ElementSelector marker;
    private Selection selection;
    private ElementSelectionOptions options;
    private Scope scope;
    private Rule.ElementOperation operation = new Rule.Remove(false);
    private WindowBinding preview;
    private CapturedPreview beforePreview;
    private boolean stale;

    EditSession(WindowRuntime runtime) { this.runtime = runtime; }

    public View selected() { return selected; }
    public View evidence() { return evidence; }
    public Rule.ElementSelector marker() { return marker; }
    public Selection selection() { return selection; }
    public ElementSelectionOptions options() { return options; }
    public Rule draft() { return scope == null ? null : scope.rule; }
    public boolean stale() { return stale; }
    public boolean previewing() { return preview != null; }
    public Rule.ElementOperation operation() { return operation; }

    public boolean needsPreview() {
        return needsPreview(options, operation);
    }

    static boolean needsPreview(ElementSelectionOptions options, Rule.ElementOperation operation) {
        return options != null && (options.all() || options.item() || operation instanceof Rule.Modify);
    }

    /** A new operation changes no selection evidence. Rejected values leave the old draft intact. */
    public void configure(Rule.ElementOperation next) {
        if (stale || selection == null || previewing() || next == null) throw new IllegalArgumentException();
        if (scope != null) {
            Rule.ElementRule rule = ((Rule.ElementRule) scope.rule).withOperation(next);
            scope = new Scope(rule, RuleCodec.encode(ActiveRules.validate(rule)), scope.views, scope.witnesses);
        }
        operation = next;
    }

    public void attach(WindowSession session) {
        reset();
        window = session;
    }

    public void reset() {
        window = null;
        releaseEvidence();
        clearSelection();
        stale = false;
    }

    public void releaseEvidence() {
        if (evidence != null && evidence != selected) evidence.removeOnAttachStateChangeListener(this);
        evidence = null;
        marker = null;
        scope = null;
    }

    public void clearSelection() {
        if (selected != null && selected != evidence) selected.removeOnAttachStateChangeListener(this);
        selected = null;
        selection = null;
        options = null;
        operation = new Rule.Remove(false);
        scope = null;
        cancelPreview();
    }

    public boolean pinEvidence(View candidate, Rule.ElementSelector expected) {
        WindowTree tree = observe();
        if (expected == null || tree == null || !RuleCapture.sameMarker(tree.snapshot(), tree.index(candidate), expected))
            return false;
        releaseEvidence();
        evidence = candidate;
        marker = expected;
        if (evidence != selected) evidence.addOnAttachStateChangeListener(this);
        return true;
    }

    private WindowTree observe() {
        WindowSession current = window;
        if (current == null || stale) return null;
        long revision = current.bindingRevision();
        WindowTree tree = runtime.inspect(current);
        if (stale || current != window || current.bindingRevision() != revision || tree == null
                || !tree.snapshot().complete() || !runtime.packageName().equals(tree.snapshot().packageName())) return null;
        return tree;
    }

    private WindowTree inspect() {
        WindowTree tree = observe();
        if (tree == null) return null;
        if (evidence != null && !RuleCapture.sameMarker(tree.snapshot(), tree.index(evidence), marker)) return null;
        return tree;
    }

    public boolean captureWindow() {
        clearSelection();
        if (window == null || !window.canClose()) return false;
        WindowTree tree = inspect();
        if (tree == null) return false;
        try {
            Rule rule = RuleCapture.close(tree.snapshot(), tree.index(evidence));
            if (rule == null) return false;
            scope = new Scope(rule, RuleCodec.encode(rule), Set.of(), Set.of());
            return true;
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    public boolean select(View view, ElementSelectionOptions requested) {
        if (view == null || stale || previewing() || requested != null && view != selected) return false;
        if (view != selected) {
            clearSelection();
            selected = view;
            if (selected != evidence) selected.addOnAttachStateChangeListener(this);
        }
        scope = null;
        WindowTree tree = inspect();
        if (tree == null || selected != view) return false;
        int index = tree.index(view);
        if (index < 1) return false;
        try {
            var result = RuleCapture.select(tree.snapshot(), index, tree.index(evidence), requested, operation);
            int root = RuleCapture.itemRoot(tree.snapshot(), index);
            boolean available = root > 0 && runtime.itemsEnabled();
            if (requested != null && requested.item() && !available) return false;
            if (result.rule() != null) {
                Set<View> views = instances(tree, result.targets());
                Set<View> witnesses = result.rule().target() == Rule.Target.ITEM_ROOT
                        ? instances(tree, RuleCapture.targets(RuleCapture.evidenceRule(result.rule()), tree.snapshot()))
                        : Set.of();
                scope = new Scope(result.rule(), RuleCodec.encode(result.rule()), views, witnesses);
            }
            selection = new Selection(result.count(), available,
                    root > 0 ? tree.snapshot().nodes().get(root).viewType() : null,
                    result.targets().size(), result.ambiguousGroups());
            options = requested;
            if (options == null) {
                Rule.ElementSelector initial = result.rule() == null ? null : result.rule().element();
                options = new ElementSelectionOptions(initial == null ? null : initial.text(),
                        initial == null ? null : initial.description(), initial != null && initial.parentClass() != null,
                        initial != null && initial.path() != null, false);
            }
            return true;
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    private static Set<View> instances(WindowTree tree, List<Integer> indices) {
        Set<View> views = Collections.newSetFromMap(new IdentityHashMap<>());
        for (int index : indices) views.add(tree.view(index));
        if (views.size() != indices.size()) throw new IllegalArgumentException("Duplicate instance");
        return views;
    }

    public boolean valid() {
        Scope expected = scope;
        if (expected == null || window == null || !window.root().isShown()
                || window.root().getWindowVisibility() != View.VISIBLE) return false;
        WindowTree tree = inspect();
        if (tree == null || scope != expected) return false;
        if (expected.rule instanceof Rule.WindowRule) {
            return window.canClose() && RuleCapture.matches(expected.rule, tree.snapshot(), -1) && scope == expected;
        }
        Rule.ElementRule rule = (Rule.ElementRule) expected.rule;
        if (preview != null && !preview.isPreviewing(rule)) return false;
        if (scope != expected) return false;
        var summary = ReferenceMatcher.evaluate(rule, tree.snapshot()).summary();
        if (summary.incomplete() || summary.evidenceCount() != selection.count
                || summary.ambiguousGroups() != selection.ambiguousGroups) return false;
        if (!expected.witnesses.isEmpty()) {
            var hits = RuleCapture.targets(RuleCapture.evidenceRule(rule), tree.snapshot());
            if (!expected.witnesses.equals(instances(tree, hits))) return false;
        }
        return expected.views.equals(instances(tree, summary.targets())) && scope == expected;
    }

    public String capture() {
        if (needsPreview() && !previewing()) return null;
        try {
            if (valid()) return scope.encoded;
        } catch (RuntimeException ignored) {
            // Host access may fail during teardown. Never submit an unverified draft.
        }
        cancelPreview();
        return null;
    }

    public boolean preview(CapturedPreview image) {
        beforePreview = image;
        boolean applied = false;
        try {
            Scope expected = scope;
            WindowBinding binding = runtime.binding(window);
            if (binding == null || expected == null || !valid() || !(expected.rule instanceof Rule.ElementRule rule)) return false;
            preview = binding;
            // A refused preview is already rolled back by the binding.
            if (!binding.preview(expected.views, rule)) {
                preview = null;
                return false;
            }
            applied = scope == expected && preview == binding;
            return applied;
        } finally {
            if (!applied) cancelPreview();
        }
    }

    public CapturedPreview takeImage() {
        CapturedPreview image = beforePreview;
        beforePreview = null;
        return image;
    }

    public void cancelPreview() {
        WindowBinding old = preview;
        preview = null;
        CapturedPreview image = takeImage();
        try {
            if (image != null) image.image().recycle();
        } finally {
            if (old != null) old.cancelPreview();
        }
    }

    /** A layout callback may only invalidate. The binding drops its preview on the same stack. */
    WindowBinding invalidate(Predicate<View> affected) {
        if (!(selected != null && affected.test(selected) || evidence != null && affected.test(evidence)
                || scope != null && (scope.views.stream().anyMatch(affected)
                || scope.witnesses.stream().anyMatch(affected)))) return null;
        WindowBinding old = preview;
        preview = null;
        stale = true;
        releaseEvidence();
        clearSelection();
        return old;
    }

    void detached(WindowSession session) {
        if (window != session) return;
        preview = null; // The detached binding is being disposed by WindowRuntime.
        reset();
        stale = true;
    }

    @Override public void onViewAttachedToWindow(View v) {}
    @Override public void onViewDetachedFromWindow(View v) {
        if (v == selected || v == evidence) {
            stale = true;
            releaseEvidence();
            clearSelection();
        }
    }
}
