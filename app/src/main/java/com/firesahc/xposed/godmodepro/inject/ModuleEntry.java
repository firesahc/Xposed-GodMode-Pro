package com.firesahc.xposed.godmodepro.inject;

import android.app.Application;
import android.app.Instrumentation;
import android.content.Context;
import android.os.Process;
import java.util.concurrent.atomic.AtomicBoolean;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticCodes;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticLevel;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticRole;
import com.firesahc.xposed.godmodepro.diagnostics.core.DiagnosticRuntime;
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
                            DiagnosticRuntime.failure(DiagnosticCodes.Code.MODULE_INIT, DiagnosticLevel.ERROR,
                                    DiagnosticRole.SYSTEM, null, "SYSTEM_ENDPOINT_UNAVAILABLE", unavailable);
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
                            DiagnosticRuntime.failure(DiagnosticCodes.Code.MODULE_INIT, DiagnosticLevel.ERROR,
                                    DiagnosticRole.TARGET, pkg.packageName, "TARGET_DISABLED", failure);
                        }
                    }
                });
            }
        } catch (Throwable incompatible) {
            DiagnosticRuntime.failure(DiagnosticCodes.Code.MODULE_INIT, DiagnosticLevel.ERROR,
                    Process.isApplicationUid(Process.myUid()) ? DiagnosticRole.TARGET : DiagnosticRole.SYSTEM,
                    pkg.packageName, "UNSUPPORTED_RUNTIME", incompatible);
        }
    }
}
