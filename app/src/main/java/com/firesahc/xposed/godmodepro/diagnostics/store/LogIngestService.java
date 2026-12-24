package com.firesahc.xposed.godmodepro.diagnostics.store;

import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;
import android.os.Process;

import com.firesahc.xposed.godmodepro.ipc.ILogIngress;

/** System-only ingress; all file work stays on the manager-owned writer thread. */
public final class LogIngestService extends Service {
    private final ILogIngress.Stub binder = new ILogIngress.Stub() {
        @Override public String[] policy() {
            if (Binder.getCallingUid() != Process.SYSTEM_UID) throw new SecurityException();
            var store = DiagnosticsStore.get();
            return store == null ? null : store.policy();
        }
        @Override public int offer(long generation, long version, byte[] batch) {
            if (Binder.getCallingUid() != Process.SYSTEM_UID) return DiagnosticsStore.INVALID;
            DiagnosticsStore store = DiagnosticsStore.get();
            return store == null ? DiagnosticsStore.BUSY : store.accept(generation, version, batch);
        }
    };

    @Override public IBinder onBind(Intent intent) {
        return intent != null && "com.firesahc.xposed.godmodepro.LOG_INGEST_V1".equals(intent.getAction())
                ? binder : null;
    }
}
