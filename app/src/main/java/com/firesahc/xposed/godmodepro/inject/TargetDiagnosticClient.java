package com.firesahc.xposed.godmodepro.inject;

import android.os.Binder;
import android.os.Process;
import com.firesahc.xposed.godmodepro.diagnostics.api.*;
import com.firesahc.xposed.godmodepro.diagnostics.core.*;
import com.firesahc.xposed.godmodepro.ipc.*;

final class TargetDiagnosticClient extends RemoteEvents {
    private final String app;
    private volatile Object session;
    private volatile ILogIngress remote;
    private int capabilities;

    TargetDiagnosticClient(String app) { super(app, 128); this.app = app; }

    synchronized void connect(IAuthority authority, ITarget target) {
        Object token = new Object();
        session = token;
        atomicIngress = false;
        capabilities = 0;
        update(LogPolicy.UNKNOWN);
        remote = null;
        if (authority == null) return;
        worker.execute(() -> {
            if (session != token) return;
            try {
                var channel = authority.openDiagnostics(app, target, 1, new ILogPolicy.Stub() {
                    @Override public void changed(String[] fields) {
                        if (Binder.getCallingUid() != Process.SYSTEM_UID) return;
                        worker.execute(() -> {
                            var active = remote;
                            if (session != token || active == null) return;
                            // Random policy versions are not ordered. A delayed notification
                            // must not overwrite a newer policy learned during a handshake.
                            try { apply(token, active, active.policy()); }
                            catch (android.os.RemoteException | RuntimeException unavailable) {
                                if (session == token) update(LogPolicy.UNKNOWN);
                            }
                        });
                    }
                });
                if (channel != null) {
                    int flags;
                    try { flags = channel.capabilities(); }
                    catch (android.os.RemoteException | RuntimeException legacy) { flags = 0; }
                    synchronized (this) {
                        if (session != token) return;
                        atomicIngress = (flags & ILogIngress.ATOMIC_OFFER) != 0;
                        capabilities = flags;
                    }
                    apply(token, channel, channel.policy());
                }
            } catch (Exception | LinkageError legacy) { retire(token); }
        });
    }

    private synchronized void retire(Object token) {
        if (session != token) return;
        session = null;
        remote = null;
        update(LogPolicy.UNKNOWN);
    }

    private void apply(Object token, ILogIngress channel, String[] fields) {
        LogPolicy next;
        try { next = LogPolicy.read(fields); }
        catch (NumberFormatException malformed) { next = LogPolicy.UNKNOWN; }
        boolean changed;
        int flags;
        synchronized (this) {
            if (session != token || channel == null) return;
            remote = channel;
            changed = !policy.equals(next);
            update(next);
            flags = capabilities;
        }
        confirm(channel, flags, next);
        if (!changed || !next.known() || next.mode() == 0) return;
        reportDrops(DiagnosticRole.TARGET);
        DiagnosticRuntime.emit(DiagnosticCodes.Code.TARGET_REGISTER, DiagnosticLevel.INFO,
                DiagnosticRole.TARGET, null, b -> b.phase("READY"));
    }

    static void confirm(ILogIngress channel, int flags, LogPolicy applied) {
        if ((flags & ILogIngress.CONFIRM_POLICY) == 0 || !applied.known()) return;
        try { channel.confirmPolicy(applied.generation(), applied.version()); }
        catch (android.os.RemoteException | RuntimeException | LinkageError ignored) { /* Best effort receipt. */ }
    }

    @Override protected void pump() throws Exception {
        var token = session;
        var channel = remote;
        var p = policy;
        if (channel == null || !p.known() || token != session) return;
        var batch = local.drain(8);
        try {
            if (send(channel, p, batch) == LogPolicy.STALE && token == session) {
                update(LogPolicy.UNKNOWN);
                apply(token, channel, channel.policy());
            }
            else reportDrops(DiagnosticRole.TARGET);
        } catch (Exception | LinkageError failure) {
            retire(token);
            throw failure;
        } finally { if (local.size() > 0) wake(250); }
    }
}
