package com.firesahc.xposed.godmodepro.runtime.window;

import android.app.Activity;
import android.app.Application;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.os.Bundle;
import android.os.Looper;
import android.view.View;
import android.view.Window;
import android.view.inspector.WindowInspector;
import android.widget.PopupWindow;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticCodes.Code;

import java.lang.ref.WeakReference;
import java.util.WeakHashMap;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;

import static com.firesahc.xposed.godmodepro.runtime.window.WindowSession.Kind;

/** Confined to the application main thread. Snapshot discovery never infers close authority. */
final class WindowRegistry implements Application.ActivityLifecycleCallbacks,
        View.OnAttachStateChangeListener {
    interface Events {
        void changed(WindowSession session);
        void detached(WindowSession session);
    }

    private final Application application;
    private final Events events;
    private final IdentityHashMap<View, WindowSession> attached = new IdentityHashMap<>();
    private record Pending(Kind kind, WeakReference<Object> owner) {}
    private final WeakHashMap<View, Pending> pending = new WeakHashMap<>();
    private long serial;
    private boolean started;

    WindowRegistry(Application application, Events events) {
        this.application = application;
        this.events = events;
    }

    void start() {
        if (started) return;
        started = true;
        application.registerActivityLifecycleCallbacks(this);
        reconcile();
    }

    void stop() {
        if (!started) return;
        started = false;
        application.unregisterActivityLifecycleCallbacks(this);
        for (View root : new ArrayList<>(pending.keySet())) root.removeOnAttachStateChangeListener(this);
        pending.clear();
        for (View root : new ArrayList<>(attached.keySet())) remove(root);
    }

    List<WindowSession> windows() {
        reconcile();
        List<WindowSession> result = new ArrayList<>(attached.values());
        result.sort(Comparator.comparingLong(WindowSession::id).reversed());
        return result;
    }

    boolean contains(WindowSession session) {
        return session != null && attached.get(session.root()) == session
                && session.root().isAttachedToWindow();
    }

    private void reconcile() {
        if (!started) return;
        for (View root : new ArrayList<>(attached.keySet())) {
            if (!root.isAttachedToWindow()) onViewDetachedFromWindow(root);
        }
        try {
            for (View root : WindowInspector.getGlobalWindowViews()) {
                if (root.getHandler() == null || root.getHandler().getLooper() != Looper.getMainLooper()) continue;
                Activity activity = activityOf(root.getContext());
                if (activity != null && activity.getWindow().peekDecorView() == root) {
                    observe(root, Kind.ACTIVITY, activity);
                } else {
                    observe(root, Kind.UNKNOWN, null);
                }
            }
        } catch (RuntimeException ignored) {
            // An incomplete snapshot must never discard live sessions.
        }
    }

    void shown(Object owner) {
        if (!started || Looper.myLooper() != Looper.getMainLooper()) return;
        if (owner instanceof Dialog dialog && dialog.isShowing()) {
            Window w = dialog.getWindow();
            if (w != null) observe(w.peekDecorView(), Kind.DIALOG, dialog);
        } else if (owner instanceof PopupWindow popup && popup.isShowing()) {
            View content = popup.getContentView();
            if (content != null) observe(content.getRootView(), Kind.POPUP, popup);
        }
    }

    private static Activity activityOf(Context context) {
        for (int i = 0; i < 32 && context instanceof ContextWrapper wrapper; i++) {
            if (context instanceof Activity a) return a;
            context = wrapper.getBaseContext();
        }
        return null;
    }

    private void observe(View root, Kind kind, Object owner) {
        if (root == null) return;
        // addView returns before the first traversal attaches the decor. Keep its actual
        // owner, otherwise a later snapshot would only yield an UNKNOWN window.
        if (!root.isAttachedToWindow()) {
            if (owner != null && pending.put(root, new Pending(kind, new WeakReference<>(owner))) == null) {
                root.addOnAttachStateChangeListener(this);
            }
            return;
        }
        if (pending.remove(root) != null) root.removeOnAttachStateChangeListener(this);
        WindowSession session = attached.get(root);
        boolean first = session == null;
        if (first) {
            session = new WindowSession(++serial, root);
            attached.put(root, session);
            root.addOnAttachStateChangeListener(this);
        }
        if (!first && kind == Kind.UNKNOWN) return;
        Activity host = owner instanceof Activity a ? a : activityOf(root.getContext());
        if (host == null && owner instanceof Dialog dialog) host = dialog.getOwnerActivity();
        if (host == null && owner instanceof PopupWindow popup && popup.getContentView() != null)
            host = activityOf(popup.getContentView().getContext());
        String component = host == null ? "" : host.getComponentName().flattenToString();
        boolean identified = session.identify(kind, owner, component);
        if (first) WindowDiagnostics.lifecycle(Code.WINDOW_ATTACH, session);
        if (identified || first) events.changed(session);
    }

    private void remove(View root) {
        WindowSession session = attached.remove(root);
        if (session == null) return;
        WindowDiagnostics.lifecycle(Code.WINDOW_DETACH, session);
        root.removeOnAttachStateChangeListener(this);
        session.release();
        events.detached(session);
    }

    @Override public void onActivityResumed(Activity activity) {
        if (!started || Looper.myLooper() != Looper.getMainLooper()) return;
        try {
            observe(activity.getWindow().peekDecorView(), Kind.ACTIVITY, activity);
        } catch (RuntimeException ignored) { /* WindowInspector will retry on demand. */ }
    }

    @Override public void onActivityDestroyed(Activity activity) {
        pending.entrySet().removeIf(entry -> {
            if (entry.getValue().owner().get() != activity) return false;
            entry.getKey().removeOnAttachStateChangeListener(this);
            return true;
        });
        for (WindowSession s : new ArrayList<>(attached.values())) {
            if (s.belongsTo(activity)) remove(s.root());
        }
    }

    @Override public void onViewAttachedToWindow(View view) {
        Pending candidate = pending.remove(view);
        if (candidate == null) return;
        view.removeOnAttachStateChangeListener(this);
        if (!started) return;
        Object owner = candidate.owner().get();
        if (owner != null) observe(view, candidate.kind(), owner);
    }

    @Override public void onViewDetachedFromWindow(View view) {
        WindowSession session = attached.get(view);
        if (session != null && session.closeAttempted())
            WindowDiagnostics.lifecycle(Code.WINDOW_CLOSE_OBSERVED, session);
        remove(view);
    }
    @Override public void onActivityCreated(Activity activity, Bundle state) {}
    @Override public void onActivityStarted(Activity activity) {}
    @Override public void onActivityPaused(Activity activity) {}
    @Override public void onActivityStopped(Activity activity) {}
    @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) {}
}
