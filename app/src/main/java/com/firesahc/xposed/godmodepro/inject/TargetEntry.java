package com.firesahc.xposed.godmodepro.inject;

import android.app.Application;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Process;
import android.os.RemoteException;
import android.util.Log;
import com.firesahc.xposed.godmodepro.ipc.Discovery;
import com.firesahc.xposed.godmodepro.ipc.IAuthority;
import com.firesahc.xposed.godmodepro.ipc.IResult;
import com.firesahc.xposed.godmodepro.ipc.ITarget;
import com.firesahc.xposed.godmodepro.ipc.PreviewPixels;
import com.firesahc.xposed.godmodepro.platform.xposed.WindowHooks;
import com.firesahc.xposed.godmodepro.runtime.window.ForegroundMonitor;
import com.firesahc.xposed.godmodepro.runtime.window.WindowRuntime;
import com.firesahc.xposed.godmodepro.runtime.editor.TargetEditor;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

final class TargetEntry extends ITarget.Stub {
    private final Application app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final WindowRuntime runtime;
    private final ForegroundMonitor foreground;
    private volatile IBinder authorized;
    private boolean automatic;
    private TargetEditor editor; // Main thread only, scoped to one editing grant.
    private final ScheduledExecutorService connection = Executors.newSingleThreadScheduledExecutor(
            r -> new Thread(r, "GodModePro-connect"));
    private IAuthority connected;
    private IBinder grant;
    private int controller = -1;
    private long revision = -1;
    private final Runnable expire = () -> {
        IBinder old = grant;
        dropGrant();
        if (old != null) connection.execute(() -> {
            try { if (connected != null) connected.expireGrant(old); }
            catch (RemoteException | RuntimeException ignored) { }
        });
    };

    static void start(Application app) {
        TargetEntry entry = new TargetEntry(app);
        WindowHooks.install(entry.runtime);
        if (com.firesahc.xposed.godmodepro.rule.ActiveRules.itemLab(app.getPackageName()))
            com.firesahc.xposed.godmodepro.platform.xposed.ListHooks.install(app.getClassLoader(), entry.runtime);
        entry.runtime.start();
        entry.connection.execute(() -> entry.connect(0));
    }

    private TargetEntry(Application app) {
        this.app = app;
        runtime = new WindowRuntime(app);
        foreground = new ForegroundMonitor(app, runtime, this::report);
    }

    private void report(ForegroundMonitor.State state) {
        if (!state.visible()) dropGrant();
        connection.execute(() -> {
            if (connected == null) return;
            try {
                connected.reportFocus(app.getPackageName(), this, state.visible(), state.focused());
            } catch (RemoteException | RuntimeException unavailable) {
                // A manual-only authority has no focus transactions. Rule delivery is independent.
            }
        });
    }

    private void connect(int attempt) {
        try {
            IAuthority authority = Discovery.connect(app);
            authority.registerTarget(app.getPackageName(), this);
            // Hold the proxy as long as its death recipient is needed.
            connected = authority;
            authority.asBinder().linkToDeath(() -> {
                authorized = null;
                main.post(() -> { dropGrant(); revision = -1; });
                connection.execute(() -> { connected = null; connect(0); });
            }, 0);
            main.post(foreground::reconnect);
            Log.i("GodModePro", "Target registered");
        } catch (Exception unavailable) {
            if (attempt == 0) Log.w("GodModePro", "Authority unavailable", unavailable);
            connection.schedule(() -> connect(attempt + 1), 1L << Math.min(6, attempt), TimeUnit.SECONDS);
        }
    }

    @Override public void snapshot(long version, List<String> rules) {
        if (Binder.getCallingUid() != Process.SYSTEM_UID || rules == null) return;
        main.post(() -> {
            if (version <= revision) return;
            try {
                runtime.setRules(rules);
                revision = version;
                Log.i("GodModePro", "Snapshot " + version + " count=" + rules.size());
            } catch (RuntimeException failure) {
                Log.w("GodModePro", "Snapshot ignored", failure);
            }
        });
    }

    private void dropGrant() {
        main.removeCallbacks(expire);
        grant = null;
        automatic = false;
        controller = -1;
        TargetEditor previous = editor;
        editor = null;
        if (previous == null) return;
        try { previous.reset(); }
        catch (RuntimeException failure) { Log.w("GodModePro", "Could not clear selection", failure); }
    }

    @Override public void authorize(IBinder token, int uid) { authorize(token, uid, false); }

    @Override public void authorizeForeground(IBinder token, int uid) { authorize(token, uid, true); }

    private void authorize(IBinder token, int uid, boolean follow) {
        if (Binder.getCallingUid() != Process.SYSTEM_UID) return;
        // Reject already-queued commands as soon as the revocation arrives on the binder thread.
        authorized = token;
        main.post(() -> {
            if (authorized != token) return;
            dropGrant();
            if (token != null) {
                ForegroundMonitor.State state = foreground.current();
                if (!state.visible() || follow && !state.focused()) return;
                automatic = follow;
                grant = token;
                controller = uid;
                main.postDelayed(expire, 8000);
            }
        });
    }

    @Override public void command(IBinder token, String action, IResult callback) {
        int caller = Binder.getCallingUid();
        if (callback == null) return;
        main.post(() -> {
            Bundle answer = new Bundle();
            try {
                if (grant == null || token != authorized || token != grant || caller != controller
                        || !grant.isBinderAlive()) throw new SecurityException();
                ForegroundMonitor.State state = foreground.current();
                if (!state.visible()) {
                    expire.run();
                    throw new SecurityException();
                }
                // The toolbar's text field can transiently own focus even after Apply. Only
                // draft configuration and status are safe during this handoff.
                if (automatic && !state.focused() && !"status".equals(action)
                        && (action == null || !action.startsWith("condition:"))) throw new SecurityException();
                main.removeCallbacks(expire);
                main.postDelayed(expire, 8000);
                if (editor == null) editor = new TargetEditor(runtime);
                if ("capture".equals(action) || PreviewPixels.CAPTURE.equals(action)) {
                    String rule = editor.capture();
                    answer.putString("rule", rule);
                    if (rule != null && PreviewPixels.CAPTURE.equals(action))
                        PreviewPixels.put(answer, editor.takePreview());
                } else if ("reset".equals(action)) {
                    editor.reset();
                    answer = editor.command("status");
                } else if (PreviewPixels.PREVIEW.equals(action)) {
                    answer = editor.command("preview", true);
                } else answer = editor.command(action);
                if ("status".equals(action)) answer.putBoolean(PreviewPixels.SUPPORTED, true);
            } catch (RuntimeException invalid) {
                answer.putBoolean("error", true);
            }
            try {
                callback.complete(answer);
            } catch (RemoteException | RuntimeException ignored) {
                // A transport that rejects descriptors can still carry the rule.
                if (answer.containsKey("rule")) {
                    Bundle fallback = new Bundle();
                    fallback.putString("rule", answer.getString("rule"));
                    try { callback.complete(fallback); } catch (RemoteException | RuntimeException lost) { }
                }
            } finally {
                PreviewPixels.close(answer);
            }
        });
    }
}
