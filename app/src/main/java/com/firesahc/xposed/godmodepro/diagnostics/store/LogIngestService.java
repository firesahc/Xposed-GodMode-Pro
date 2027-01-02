package com.firesahc.xposed.godmodepro.diagnostics.store;

import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;
import android.os.Process;

import com.firesahc.xposed.godmodepro.ipc.ILogIngress;
import com.firesahc.xposed.godmodepro.ipc.ILogCheckpoint;

/** System-only ingress; all file work stays on the manager-owned writer thread. */
public final class LogIngestService extends Service {
    private final ILogIngress.Stub binder = new ILogIngress.Stub() {
        @Override public int capabilities() {
            return Binder.getCallingUid() == Process.SYSTEM_UID
                    ? ATOMIC_OFFER | ASYNC_CHECKPOINT | AGGREGATE_RECEIPTS : 0;
        }
        @Override public boolean confirmPolicy(long generation, long version) { return false; }
        @Override public void applied(long generation, long version, int confirmed, int total) {
            if (Binder.getCallingUid() != Process.SYSTEM_UID) return;
            var store = DiagnosticsStore.get();
            if (store != null) store.applied(generation, version, confirmed, total);
        }
        @Override public void checkpoint(long generation, long version, ILogCheckpoint callback) {
            if (Binder.getCallingUid() != Process.SYSTEM_UID || callback == null) return;
            var store = DiagnosticsStore.get();
            if (store == null) finish(callback, false);
            else store.sink().checkpoint(generation, version)
                    .whenComplete((ok, error) -> finish(callback, error == null && Boolean.TRUE.equals(ok)));
        }
        private void finish(ILogCheckpoint callback, boolean ok) {
            try { callback.finished(ok); }
            catch (android.os.RemoteException | RuntimeException ignored) { /* The caller may have timed out. */ }
        }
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
