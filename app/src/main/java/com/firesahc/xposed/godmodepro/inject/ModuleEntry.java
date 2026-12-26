package com.firesahc.xposed.godmodepro.inject;

import android.app.Application;
import android.app.Instrumentation;
import android.content.Context;
import android.content.pm.ApplicationInfo;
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
                String expected = pkg.packageName;
                XposedHelpers.findAndHookMethod(Instrumentation.class, "callApplicationOnCreate",
                        Application.class, new XC_MethodHook() {
                    private static final String DEFERRED = "godmodepro.resolveAfterCreate";

                    @Override protected void beforeHookedMethod(MethodHookParam param) {
                        if (!started.get() && resolve((Application) param.args[0], expected, false))
                            param.setObjectExtra(DEFERRED, Boolean.TRUE);
                    }

                    @Override protected void afterHookedMethod(MethodHookParam param) {
                        if (!started.get() && !param.hasThrowable() && Boolean.TRUE.equals(param.getObjectExtra(DEFERRED)))
                            resolve((Application) param.args[0], expected, true);
                    }
                });
            }
        } catch (Throwable incompatible) {
            DiagnosticRuntime.failure(DiagnosticCodes.Code.MODULE_INIT, DiagnosticLevel.ERROR,
                    Process.isApplicationUid(Process.myUid()) ? DiagnosticRole.TARGET : DiagnosticRole.SYSTEM,
                    pkg.packageName, "UNSUPPORTED_RUNTIME", incompatible);
        }
    }

    // Only an unresolved wrapper gets a second look, on the same onCreate invocation.
    private static boolean resolve(Application supplied, String expected, boolean afterCreate) {
        try {
            Context base = supplied.getBaseContext();
            Context active = base == null ? null : base.getApplicationContext();
            Application application = active instanceof Application a ? a : null;
            TargetIdentity source = identity(supplied);
            TargetIdentity candidate = source;
            if (application != supplied)
                candidate = afterCreate && application != null ? identity(application) : null;
            TargetIdentity.Decision decision = TargetIdentity.decide(expected, Process.myUid(), source,
                    candidate, application == supplied, afterCreate);
            if (decision == TargetIdentity.Decision.DEFER) return true;
            if (decision == TargetIdentity.Decision.START) {
                if (started.compareAndSet(false, true)) TargetEntry.start(application, expected);
            } else {
                DiagnosticRuntime.failure(DiagnosticCodes.Code.MODULE_INIT, DiagnosticLevel.WARN,
                        DiagnosticRole.TARGET, null, decision.name(), null);
            }
        } catch (Throwable failure) {
            DiagnosticRuntime.failure(DiagnosticCodes.Code.MODULE_INIT, DiagnosticLevel.ERROR,
                    DiagnosticRole.TARGET, null, "TARGET_DISABLED", failure);
        }
        return false;
    }

    private static TargetIdentity identity(Application app) {
        Context base = app.getBaseContext();
        if (base == null) return null;
        ApplicationInfo info = base.getApplicationInfo();
        if (info == null) return null;
        return new TargetIdentity(app.getPackageName(), base.getPackageName(), info.packageName, info.uid);
    }
}
