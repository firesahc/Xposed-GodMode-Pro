package com.firesahc.xposed.godmodepro.authority;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Bundle;
import android.os.IBinder;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import com.firesahc.xposed.godmodepro.ipc.Discovery;
import com.firesahc.xposed.godmodepro.ipc.IStorage;

/** Run only on the authority's I/O worker. */
final class StoreConnection {
    private final Context context;
    StoreConnection(Context context) { this.context = context; }

    Bundle request(String app, String id, String add, String remove) throws Exception {
        var ready = new CompletableFuture<IStorage>();
        ServiceConnection connection = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder binder) {
                ready.complete(IStorage.Stub.asInterface(binder));
            }
            @Override public void onServiceDisconnected(ComponentName name) { ready.cancel(false); }
            @Override public void onBindingDied(ComponentName name) { ready.cancel(false); }
            @Override public void onNullBinding(ComponentName name) { ready.cancel(false); }
        };
        Intent intent = new Intent().setClassName(Discovery.APP, Discovery.APP + ".storage.RuleStorageService");
        try {
            if (!context.bindService(intent, connection, Context.BIND_AUTO_CREATE))
                throw new IllegalStateException("存储服务不可用");
            return ready.get(3, TimeUnit.SECONDS).transactRules(app, id, add, remove);
        } finally {
            try { context.unbindService(connection); } catch (IllegalArgumentException ignored) { }
        }
    }
}
