package com.firesahc.xposed.godmodepro.inject;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.RemoteException;
import com.firesahc.xposed.godmodepro.authority.Authority;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticCodes;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticLevel;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticRole;
import com.firesahc.xposed.godmodepro.diagnostics.core.DiagnosticRuntime;
import com.firesahc.xposed.godmodepro.ipc.Discovery;
import com.firesahc.xposed.godmodepro.ipc.ILink;

final class SystemEntry {
    static void start(Context context) {
        HandlerThread thread = new HandlerThread("GodModePro-discovery");
        thread.start();
        Handler handler = new Handler(thread.getLooper());
        Authority authority = new Authority(context);
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context ignored, Intent intent) {
                try {
                    Bundle extras = intent.getExtras();
                    if (extras == null || !Discovery.ACTION.equals(intent.getAction())) return;
                    ILink link = ILink.Stub.asInterface(extras.getBinder("link"));
                    if (link != null) link.connected(Discovery.VERSION, authority);
                } catch (RemoteException | RuntimeException ignoredFailure) {
                    // Malformed or dead client. Never fail the system process.
                }
            }
        };
        IntentFilter filter = new IntentFilter(Discovery.ACTION);
        if (Build.VERSION.SDK_INT >= 33)
            context.registerReceiver(receiver, filter, null, handler, Context.RECEIVER_EXPORTED);
        else {
            // API 30–32 do not expose the receiver export flags.
            //noinspection UnspecifiedRegisterReceiverFlag
            context.registerReceiver(receiver, filter, null, handler);
        }
        IntentFilter packages = new IntentFilter(Intent.ACTION_PACKAGE_DATA_CLEARED);
        packages.addAction(Intent.ACTION_PACKAGE_REMOVED);
        packages.addDataScheme("package");
        context.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context ignored, Intent intent) {
                if (intent.getData() != null && !intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)
                        && Discovery.APP.equals(intent.getData().getSchemeSpecificPart()))
                    authority.invalidate();
            }
        }, packages, null, handler);
        DiagnosticRuntime.emit(DiagnosticCodes.Code.TARGET_REGISTER, DiagnosticLevel.INFO,
                DiagnosticRole.SYSTEM, null, b -> b.phase("authority"));
    }
}
