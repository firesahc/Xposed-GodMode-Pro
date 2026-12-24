package com.firesahc.xposed.godmodepro.inject;

import android.os.Binder;
import android.os.Process;
import com.firesahc.xposed.godmodepro.diagnostics.api.*;
import com.firesahc.xposed.godmodepro.diagnostics.core.*;
import com.firesahc.xposed.godmodepro.ipc.*;

final class TargetDiagnosticClient extends RemoteEvents {
    private final String app;
    private volatile IAuthority current;
    private ILogIngress remote;

    TargetDiagnosticClient(String app) { super(app, 128); this.app = app; }

    void connect(IAuthority authority, ITarget target) {
        current = authority;
        worker.execute(() -> {
            remote = null;
            update(LogPolicy.UNKNOWN);
            if (authority == null || authority != current) return;
            try {
                remote = authority.openDiagnostics(app, target, 1, new ILogPolicy.Stub() {
                    @Override public void changed(String[] fields) {
                        if (Binder.getCallingUid() != Process.SYSTEM_UID) return;
                        worker.execute(() -> { if (authority == current) apply(fields); });
                    }
                });
                if (remote != null) apply(remote.policy());
            } catch (Exception | LinkageError legacy) { remote = null; }
        });
    }

    private void apply(String[] fields) {
        var next = LogPolicy.read(fields);
        if (policy.equals(next)) return;
        update(next);
        DiagnosticRuntime.emit(DiagnosticCodes.Code.TARGET_REGISTER, DiagnosticLevel.INFO,
                DiagnosticRole.TARGET, null, b -> b.phase("READY"));
    }

    @Override protected void pump() throws Exception {
        if (current == null || remote == null) return;
        var batch = local.drain(8);
        try {
            if (send(remote, policy, batch) == LogPolicy.STALE) apply(remote.policy());
            else reportDrops(DiagnosticRole.TARGET);
        } finally { if (local.size() > 0) wake(250); }
    }
}
