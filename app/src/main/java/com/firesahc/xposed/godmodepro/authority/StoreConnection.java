package com.firesahc.xposed.godmodepro.authority;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Bundle;
import android.os.IBinder;
import com.firesahc.xposed.godmodepro.rule.ActiveRules;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import com.firesahc.xposed.godmodepro.ipc.Discovery;
import com.firesahc.xposed.godmodepro.ipc.IStorageV2;

/** Run only on the authority's I/O worker. */
final class StoreConnection {
    private final Context context;
    StoreConnection(Context context) { this.context = context; }

    static final class Timing {
        private final long started = System.nanoTime();
        private long phaseStart = started;
        private String phase = "BIND";

        private void enter(String next) {
            phase = next;
            phaseStart = System.nanoTime();
        }

        String phase() { return phase; }
        long phaseUs() { return TimeUnit.NANOSECONDS.toMicros(System.nanoTime() - phaseStart); }
        long totalUs() { return TimeUnit.NANOSECONDS.toMicros(System.nanoTime() - started); }
    }

    static final class Rejected extends Exception {}

    Bundle load(String app, Timing timing) throws Exception {
        return request(app, null, timing, () -> {});
    }

    Bundle write(String app, EditHistory.Mutation change, Runnable admit) throws Exception {
        return request(app, change, new Timing(), admit);
    }

    private Bundle request(String app, EditHistory.Mutation change, Timing timing, Runnable admit) throws Exception {
        var ready = new CompletableFuture<IStorageV2>();
        ServiceConnection connection = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder binder) {
                ready.complete(IStorageV2.Stub.asInterface(binder));
            }
            @Override public void onServiceDisconnected(ComponentName name) { ready.cancel(false); }
            @Override public void onBindingDied(ComponentName name) { ready.cancel(false); }
            @Override public void onNullBinding(ComponentName name) { ready.cancel(false); }
        };
        Intent intent = new Intent(Discovery.STORAGE_ACTION)
                .setClassName(Discovery.APP, Discovery.APP + ".storage.RuleStorageService");
        try {
            if (!context.bindService(intent, connection, Context.BIND_AUTO_CREATE))
                throw new IllegalStateException("Storage unavailable");
            IStorageV2 service = ready.get(3, TimeUnit.SECONDS);
            timing.enter("TRANSACT");
            admit.run();
            Bundle output = change == null ? service.transactRules(app, null, null, null)
                    : service.transactRules(app, change.request(), change.add(), change.remove());
            if (change != null && output.getBoolean("rejected")) throw new Rejected();
            timing.enter("VALIDATE");
            // Validate on the worker before touching the undo history or publishing a revision.
            ActiveRules.decodeSnapshot(app, output.getStringArrayList("rules"));
            if (change != null) {
                String expected = change.add() == null ? change.remove() : ActiveRules.decode(change.add()).id();
                if (!expected.equals(output.getString("affected")))
                    throw new IllegalStateException("Unexpected mutation receipt");
            }
            return output;
        } finally {
            try { context.unbindService(connection); } catch (IllegalArgumentException ignored) { }
        }
    }
}
