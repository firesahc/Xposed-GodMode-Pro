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
    private TargetEditor editor; // Main thread only, scoped to one editing grant.
    private final ScheduledExecutorService connection = Executors.newSingleThreadScheduledExecutor(
            r -> new Thread(r, "GodModePro-connect"));
    private IAuthority connected;
    private IBinder grant;
    private int controller = -1;
    private long revision = -1;
    private final Runnable expire = () -> dropGrant();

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
    }

    private void connect(int attempt) {
        try {
            IAuthority authority = Discovery.connect(app);
            authority.registerTarget(app.getPackageName(), this);
            // Hold the proxy as long as its death recipient is needed.
            connected = authority;
            authority.asBinder().linkToDeath(() -> {
                main.post(() -> { dropGrant(); revision = -1; });
                connection.execute(() -> { connected = null; connect(0); });
            }, 0);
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
        controller = -1;
        TargetEditor previous = editor;
        editor = null;
        if (previous == null) return;
        try { previous.reset(); }
        catch (RuntimeException failure) { Log.w("GodModePro", "Could not clear selection", failure); }
    }

    @Override public void authorize(IBinder token, int uid) {
        if (Binder.getCallingUid() != Process.SYSTEM_UID) return;
        main.post(() -> {
            dropGrant();
            if (token != null) {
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
                if (grant == null || token != grant || caller != controller || !grant.isBinderAlive())
                    throw new SecurityException();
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
