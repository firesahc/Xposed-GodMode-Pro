package com.firesahc.xposed.godmodepro.runtime.window;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Display;
import android.view.View;
import android.view.ViewTreeObserver;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** Main-thread, process-lifetime focus observation. No view content crosses IPC. */
public final class ForegroundMonitor implements Application.ActivityLifecycleCallbacks,
        ViewTreeObserver.OnWindowFocusChangeListener {
    public record State(boolean visible, boolean focused) {}
    private static final State NONE = new State(false, false);
    private final WindowRuntime runtime;
    private final Consumer<State> listener;
    private final Set<Activity> resumed = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<View, ViewTreeObserver> observers = new IdentityHashMap<>();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable refresh = this::update;
    private State last;

    public ForegroundMonitor(Application application, WindowRuntime runtime, Consumer<State> listener) {
        this.runtime = runtime;
        this.listener = listener;
        application.registerActivityLifecycleCallbacks(this);
        runtime.setListener(refresh);
    }

    public void reconnect() {
        last = null;
        update();
    }

    private void update() {
        State state = current();
        if (state.equals(last)) return;
        last = state;
        listener.accept(state);
    }

    public State current() {
        try {
            List<WindowSession> windows = runtime.windows();
            Set<View> live = Collections.newSetFromMap(new IdentityHashMap<>());
            boolean visible = false, focused = false;
            for (WindowSession window : windows) {
                if (window.kind() == WindowSession.Kind.UNKNOWN) continue;
                View root = window.root();
                if (root.getDisplay() == null || root.getDisplay().getDisplayId() != Display.DEFAULT_DISPLAY) continue;
                ViewTreeObserver observer = root.getViewTreeObserver();
                if (observer.isAlive() && observers.get(root) != observer) {
                    observer.addOnWindowFocusChangeListener(this);
                    observers.put(root, observer);
                }
                live.add(root);
                if (!root.isAttachedToWindow() || !root.isShown() || root.getWindowVisibility() != View.VISIBLE)
                    continue;
                for (Activity activity : resumed) {
                    if (activity.isFinishing() || activity.isDestroyed()) continue;
                    boolean hosted = window.kind() == WindowSession.Kind.ACTIVITY ? window.belongsTo(activity)
                            : activity.getComponentName().flattenToString().equals(window.host());
                    if (!hosted) continue;
                    visible = true;
                    focused |= root.hasWindowFocus();
                    break;
                }
            }
            observers.entrySet().removeIf(entry -> {
                if (live.contains(entry.getKey())) return false;
                ViewTreeObserver observer = entry.getValue();
                if (observer.isAlive()) observer.removeOnWindowFocusChangeListener(this);
                return true;
            });
            return new State(visible, focused);
        } catch (RuntimeException unavailable) {
            return NONE;
        }
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) { schedule(); }

    private void schedule() {
        if (!main.hasCallbacks(refresh)) main.post(refresh);
    }

    @Override public void onActivityResumed(Activity activity) {
        resumed.add(activity);
        schedule();
    }

    @Override public void onActivityPaused(Activity activity) {
        resumed.remove(activity);
        schedule();
    }

    @Override public void onActivityDestroyed(Activity activity) { onActivityPaused(activity); }
    @Override public void onActivityCreated(Activity activity, Bundle state) {}
    @Override public void onActivityStarted(Activity activity) {}
    @Override public void onActivityStopped(Activity activity) { onActivityPaused(activity); }
    @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) {}
}
