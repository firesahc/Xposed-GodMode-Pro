package com.firesahc.xposed.godmodepro.inject;

import android.app.Application;
import android.app.Instrumentation;
import android.content.Context;
import android.os.Process;
import android.util.Log;
import java.util.concurrent.atomic.AtomicBoolean;
import com.firesahc.xposed.godmodepro.ipc.Discovery;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public final class ModuleEntry implements IXposedHookLoadPackage {
    private static final AtomicBoolean started = new AtomicBoolean();

    @Override public void handleLoadPackage(XC_LoadPackage.LoadPackageParam pkg) {
        if (!pkg.isFirstApplication || Discovery.APP.equals(pkg.packageName)) return;
        try {
            if ("android".equals(pkg.packageName) && Process.myUid() == Process.SYSTEM_UID) {
                // SystemServiceManager obtains the system Context before boot phases start.
                Class<?> manager = XposedHelpers.findClass("com.android.server.SystemServiceManager", pkg.classLoader);
                XposedBridge.hookAllMethods(manager, "startBootPhase", new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam param) {
                        Object phase = param.args[param.args.length - 1];
                        if (!(phase instanceof Integer) || (int) phase < 550 || started.get()) return;
                        try {
                            Context system = (Context) XposedHelpers.getObjectField(param.thisObject, "mContext");
                            if (system != null && started.compareAndSet(false, true)) SystemEntry.start(system);
                        } catch (Throwable unavailable) {
                            Log.e("GodModePro", "System endpoint unavailable", unavailable);
                        }
                    }
                });
            } else if (Process.isApplicationUid(Process.myUid())) {
                XposedHelpers.findAndHookMethod(Instrumentation.class, "callApplicationOnCreate",
                        Application.class, new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam param) {
                        Application app = (Application) param.args[0];
                        if (!pkg.packageName.equals(app.getPackageName()) || !started.compareAndSet(false, true)) return;
                        try {
                            TargetEntry.start(app);
                        } catch (Throwable failure) {
                            Log.e("GodModePro", "Target disabled", failure);
                        }
                    }
                });
            }
        } catch (Throwable incompatible) {
            Log.e("GodModePro", "Unsupported runtime", incompatible);
        }
    }
}
