package com.firesahc.xposed.godmodepro.inject;

import android.app.Application;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Process;
import android.os.RemoteException;
import com.firesahc.xposed.godmodepro.ipc.EditorCommand;
import com.firesahc.xposed.godmodepro.ipc.Discovery;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticCodes;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticLevel;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticRole;
import com.firesahc.xposed.godmodepro.diagnostics.core.DiagnosticRuntime;
import com.firesahc.xposed.godmodepro.ipc.IAuthority;
import com.firesahc.xposed.godmodepro.ipc.IResult;
import com.firesahc.xposed.godmodepro.ipc.ITarget;
import com.firesahc.xposed.godmodepro.ipc.PreviewPixels;
import com.firesahc.xposed.godmodepro.platform.xposed.ListHooks;
import com.firesahc.xposed.godmodepro.platform.xposed.ViewHooks;
import com.firesahc.xposed.godmodepro.platform.xposed.WindowHooks;
import com.firesahc.xposed.godmodepro.runtime.window.ForegroundMonitor;
import com.firesahc.xposed.godmodepro.runtime.window.WindowRuntime;
import com.firesahc.xposed.godmodepro.runtime.editor.TargetEditor;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

final class TargetEntry extends ITarget.Stub {
    private final Application app;
    private final String packageName;
    private final TargetDiagnosticClient diagnostics;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final WindowRuntime runtime;
    private final ForegroundMonitor foreground;
    private volatile IBinder authorized;
    private boolean automatic;
    private TargetEditor.Pick pick;
    private final Runnable forgetPick = () -> pick = null;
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

    static void start(Application app, String packageName) {
        TargetEntry entry = new TargetEntry(app, packageName);
        WindowHooks.install(entry.runtime);
        // Keep binding revisions current during picker hand-off, even across editing grants.
        BooleanSupplier active = () -> entry.editor != null || entry.pick != null
                || entry.runtime.requiresBindingObservation();
        entry.runtime.start(() -> ListHooks.install(app.getClassLoader(), entry.runtime, active),
                () -> ViewHooks.install(entry.runtime, active));
        entry.connection.execute(() -> entry.connect(0));
    }

    private TargetEntry(Application app, String packageName) {
        this.app = app;
        this.packageName = packageName;
        diagnostics = new TargetDiagnosticClient(packageName);
        DiagnosticRuntime.install(diagnostics);
        runtime = new WindowRuntime(app, packageName);
        foreground = new ForegroundMonitor(app, runtime, this::report);
    }

    private void report(ForegroundMonitor.State state) {
        if (!state.visible()) dropGrant();
        connection.execute(() -> {
            if (connected == null) return;
            try {
                connected.reportFocus(packageName, this, state.visible(), state.focused());
            } catch (RemoteException | RuntimeException unavailable) {
                // A manual-only authority has no focus transactions. Rule delivery is independent.
            }
        });
    }

    private void connect(int attempt) {
        try {
            IAuthority authority = Discovery.connect(app);
            authority.registerTarget(packageName, this);
            // Hold the proxy as long as its death recipient is needed.
            connected = authority;
            authority.asBinder().linkToDeath(() -> {
                authorized = null;
                diagnostics.connect(null, this);
                main.post(() -> { dropGrant(); revision = -1; DiagnosticRuntime.revision(-1); });
                connection.execute(() -> { connected = null; connect(0); });
            }, 0);
            main.post(foreground::reconnect);
            diagnostics.connect(authority, this);
            DiagnosticRuntime.emit(DiagnosticCodes.Code.TARGET_REGISTER, DiagnosticLevel.INFO,
                    DiagnosticRole.TARGET, packageName, b -> b.phase("target"));
        } catch (Exception unavailable) {
            if (attempt == 0) DiagnosticRuntime.failure(DiagnosticCodes.Code.LINK_LOST,
                    DiagnosticLevel.WARN, DiagnosticRole.TARGET, packageName,
                    "AUTHORITY_UNAVAILABLE", unavailable);
            connection.schedule(() -> connect(attempt + 1), 1L << Math.min(6, attempt), TimeUnit.SECONDS);
        }
    }

    @Override public void snapshot(long version, List<String> rules) {
        if (Binder.getCallingUid() != Process.SYSTEM_UID || rules == null) return;
        main.post(() -> {
            if (version <= revision) return;
            try {
                if (!runtime.setRules(rules)) {
                    DiagnosticRuntime.emit(DiagnosticCodes.Code.SNAPSHOT_REJECTED, DiagnosticLevel.WARN,
                            DiagnosticRole.TARGET, null, b -> b.revision(version).reason("INVALID_SNAPSHOT"));
                    return;
                }
                revision = version;
                DiagnosticRuntime.revision(version);
                DiagnosticRuntime.emit(DiagnosticCodes.Code.SNAPSHOT_APPLIED, DiagnosticLevel.INFO,
                        DiagnosticRole.TARGET, packageName, b -> b.revision(version)
                                .count((long) rules.size()).outcome("applied"));
            } catch (RuntimeException failure) {
                DiagnosticRuntime.failure(DiagnosticCodes.Code.SNAPSHOT_REJECTED, DiagnosticLevel.WARN,
                        DiagnosticRole.TARGET, packageName, "SNAPSHOT_IGNORED", failure);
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
        catch (RuntimeException failure) { DiagnosticRuntime.failure(DiagnosticCodes.Code.EFFECT_RESTORE,
                DiagnosticLevel.WARN, DiagnosticRole.TARGET, packageName,
                "SELECTION_CLEAR_FAILED", failure); }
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
                        || !grant.isBinderAlive()) {
                    if ("status".equals(action)) answer.putBoolean("expiredGrant", true);
                    throw new SecurityException();
                }
                ForegroundMonitor.State state = foreground.current();
                if (!state.visible()) {
                    expire.run();
                    throw new SecurityException();
                }
                // The toolbar's text field can transiently own focus even after Apply. Only
                // draft configuration and status are safe during this handoff.
                EditorCommand command = EditorCommand.parse(action);
                if (!state.focused() && (automatic && !command.allowedWithoutFocus() || command.rangePreview())) {
                    // Only this pre-dispatch refusal proves that reset had no side effects.
                    if ("reset".equals(action)) answer.putBoolean("resetAwaitingFocus", true);
                    throw new SecurityException();
                }
                main.removeCallbacks(expire);
                main.postDelayed(expire, 8000);
                if (editor == null) editor = new TargetEditor(runtime);
                if (command.action().equals("op:pick")) {
                    answer = editor.command("status");
                    if (command.matches(answer.getString("selectionId"), answer.getString("selectionMode"))
                            && answer.getBoolean("imageCapable")) {
                        main.removeCallbacks(forgetPick);
                        pick = editor.preparePick();
                        if (pick != null) {
                            answer.putString("pickTicket", pick.ticket());
                            main.postDelayed(forgetPick, 180_000);
                        }
                    }
                } else if (command.action().equals("resumePick")) {
                    TargetEditor.Pick pending = pick;
                    if (pending != null && command.value().equals(pending.ticket())) {
                        pick = null;
                        main.removeCallbacks(forgetPick);
                        answer = editor.resumePick(pending);
                    } else answer = editor.command("status");
                } else if ("capture".equals(action) || PreviewPixels.CAPTURE.equals(action)) {
                    String rule = editor.capture();
                    answer.putString("rule", rule);
                    if (rule == null) {
                        answer.putBoolean("needsOperation", editor.needsOperation());
                        answer.putBoolean("recovering", editor.recovering());
                    }
                    if (rule != null && PreviewPixels.CAPTURE.equals(action))
                        PreviewPixels.put(answer, editor.takePreview());
                } else if (PreviewPixels.PREVIEW.equals(action)) {
                    answer = editor.command("preview", true);
                } else answer = editor.execute(command, PreviewPixels.RANGE.equals(command.action()));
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
                    fallback.putBoolean("recovering", answer.getBoolean("recovering"));
                    fallback.putBoolean("needsOperation", answer.getBoolean("needsOperation"));
                    try { callback.complete(fallback); } catch (RemoteException | RuntimeException lost) { }
                }
            } finally {
                PreviewPixels.close(answer);
            }
        });
    }
}
