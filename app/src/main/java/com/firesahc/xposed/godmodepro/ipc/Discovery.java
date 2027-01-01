package com.firesahc.xposed.godmodepro.ipc;

import android.content.Context;
import android.content.Intent;
import android.os.Binder;
import android.os.Bundle;
import android.os.Process;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** Only accept the handshake from the system process. No rule data in broadcasts. */
public final class Discovery {
    public static final String APP = "com.firesahc.xposed.godmodepro";
    // V10 conditions grant replacement on the observed authority revision. Rule schema stays at 7.
    public static final int VERSION = 10;
    public static final String ACTION = APP + ".DISCOVER_V" + VERSION;
    public static final String STORAGE_ACTION = APP + ".STORAGE_V" + VERSION;

    private Discovery() {}

    public static IAuthority connect(Context context) throws Exception {
        CompletableFuture<IAuthority> pending = new CompletableFuture<>();
        Bundle extras = new Bundle();
        extras.putBinder("link", new ILink.Stub() {
            @Override public void connected(int protocol, IAuthority service) {
                if (Binder.getCallingUid() == Process.SYSTEM_UID && protocol == VERSION && service != null)
                    pending.complete(service);
            }
        });
        context.sendBroadcast(new Intent(ACTION).setPackage("android")
                .addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY).putExtras(extras));
        return pending.get(3, TimeUnit.SECONDS);
    }
}
