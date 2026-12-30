package com.firesahc.xposed.godmodepro.runtime.window;

import android.app.Application;
import android.os.Handler;
import android.os.Looper;

import android.view.View;
import com.firesahc.xposed.godmodepro.runtime.execution.RuleIndex;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.function.Predicate;

/** The target process owns one main-thread runtime for all its windows. */
public final class WindowRuntime implements WindowRegistry.Events {
    private final WindowRegistry registry;
    private final String packageName;
    private final IdentityHashMap<WindowSession, WindowBinding> bindings = new IdentityHashMap<>();
    private RuleIndex rules;
    private final EditSession edit = new EditSession(this);
    private final Handler main = new Handler(Looper.getMainLooper());
    private Runnable listener;
    private final Runnable notifyWindows = () -> {
        if (listener != null) listener.run();
    };

    public WindowRuntime(Application application, String packageName) {
        this.packageName = packageName;
        rules = new RuleIndex(packageName, Collections.emptyList());
        registry = new WindowRegistry(application, this);
    }

    private Runnable installItems, installViews;
    private boolean stopped;

    public void start(Runnable installItems) {
        start(installItems, null);
    }

    public void start(Runnable installItems, Runnable installViews) {
        this.installViews = installViews;
        this.installItems = installItems;
        if (requiresBindingObservation()) ensureItems();
        registry.start();
    }

    /** Install once for editing, feed matching, or protecting early writes on cold start. */
    private void ensureItems() {
        Runnable views = installViews;
        installViews = null;
        if (views != null) views.run();
        Runnable install = installItems;
        if (install == null) return;
        installItems = null;
        install.run();
    }

    public boolean requiresBindingObservation() { return !stopped && rules.requiresBindingObservation(); }

    public void stop() {
        stopped = true;
        installItems = installViews = null;
        edit.reset();
        listener = null;
        registry.stop();
        main.removeCallbacksAndMessages(null);
    }

    public void setListener(Runnable listener) { this.listener = listener; }
    public List<WindowSession> windows() { return registry.windows(); }
    public void onWindowShown(Object owner) { registry.shown(owner); }

    public boolean setRules(List<String> encodedRules) {
        try {
            rules = new RuleIndex(packageName, encodedRules);
        } catch (IllegalArgumentException malformed) {
            return false; // Keep the last validated snapshot.
        }
        if (requiresBindingObservation()) ensureItems();
        for (WindowBinding b : new ArrayList<>(bindings.values())) b.refresh(rules);
        return true;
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

    public EditSession editSession() {
        ensureItems();
        return edit;
    }
    String packageName() { return packageName; }
    public boolean itemsEnabled() { return itemType != null; }
    WindowBinding binding(WindowSession session) { return bindings.get(session); }

    WindowTree inspect(WindowSession session) {
        WindowBinding b = bindings.get(session);
        return b == null ? null : b.inspect();
    }

    public interface Items {
        boolean isRoot(View view);
        Integer viewType(View view);
    }

    private Items itemType;

    public void enableItems(Items reader) {
        itemType = reader;
        for (WindowBinding b : bindings.values()) b.enableItems(reader);
    }

    public void disableItems() {
        itemType = null;
        edit.disableItems();
        for (WindowBinding b : new ArrayList<>(bindings.values())) b.disableItems();
        // An editor-only window may have no rule observer to request a redraw.
        if (edit.selected() != null) edit.selected().postInvalidateOnAnimation();
    }

    public void beforeItemChange(View root) {
        beginItemChange(root, false);
    }

    /** Run the returned check synchronously only on a successful bind. */
    public Runnable beforeItemBind(View root) {
        return beginItemChange(root, !stopped && rules.hasCollapseRules());
    }

    private Runnable beginItemChange(View root, boolean bind) {
        if (root == null || itemType == null || bindings.isEmpty()) return null;
        // A recycled holder can be rebound before it has a parent. In that case no frozen
        // slider in this process can prove that its old coordinates still identify the row.
        View window = root.isAttachedToWindow() ? root.getRootView() : null;
        Predicate<View> affected = subtree(root);
        WindowBinding stale = edit.invalidate(affected);
        for (WindowSession session : new ArrayList<>(bindings.keySet())) {
            if (window != null && session.root() != window) continue;
            WindowBinding binding = bindings.get(session);
            if (binding == null) continue; // A host setter may detach another window.
            session.bindingChanged();
            if (window != null) binding.rebind();
            Runnable after = binding.endBinding(affected, binding == stale, bind && window != null ? root : null);
            if (after != null) return after;
        }
        return null;
    }

    public boolean requiresEarlyObservation() { return !stopped && rules.hasEarlyCandidates(); }

    public void viewAdded(View child) {
        if (!requiresEarlyObservation() || !child.isAttachedToWindow()) return;
        View root = child.getRootView();
        for (var entry : bindings.entrySet()) {
            if (entry.getKey().root() != root) continue;
            entry.getValue().viewAdded(child);
            return;
        }
    }

    public void hostVisibility(View view) { beforeVisibility(view, View.GONE); }

    public Runnable beforeVisibility(View view, int value) {
        if (stopped || bindings.isEmpty()) return null;
        WindowBinding owner = null;
        for (WindowBinding b : bindings.values()) {
            if (b.moduleWrite(view)) return null;
            if (b.tracksVisibility(view)) owner = b;
        }
        if (owner == null && edit.selected() == null && edit.evidence() == null) return null;
        WindowBinding stale = edit.invalidate(subtree(view));
        Runnable after = owner == null ? null : owner.beforeVisibility(view, value);
        if (stale != null) stale.invalidatePreview();
        return after;
    }

    private static Predicate<View> subtree(View root) {
        return view -> {
            for (View v = view; v != null; v = v.getParent() instanceof View parent ? parent : null)
                if (v == root) return true;
            return false;
        };
    }

    @Override public void changed(WindowSession session) {
        WindowBinding b = bindings.computeIfAbsent(session,
                s -> new WindowBinding(s, registry, main, itemType));
        b.refresh(rules);
        signal();
    }

    @Override public void detached(WindowSession session) {
        edit.detached(session);
        WindowBinding b = bindings.remove(session);
        if (b != null) b.dispose();
        signal();
    }

    private void signal() {
        if (listener != null && !main.hasCallbacks(notifyWindows)) main.post(notifyWindows);
    }
}
