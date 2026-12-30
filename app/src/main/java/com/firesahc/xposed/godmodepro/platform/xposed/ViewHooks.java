package com.firesahc.xposed.godmodepro.platform.xposed;

import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;

import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticCodes;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticLevel;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticRole;
import com.firesahc.xposed.godmodepro.diagnostics.core.DiagnosticRuntime;
import com.firesahc.xposed.godmodepro.runtime.window.WindowRuntime;

import java.util.function.BooleanSupplier;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;

/** Framework View events are independent of the host's AndroidX class loader. */
public final class ViewHooks {
    private static final String RECHECK = "godmodepro.visibilityRecheck";

    private ViewHooks() {}

    public static void install(WindowRuntime runtime, BooleanSupplier active) {
        class Added extends XC_MethodHook {
            boolean enabled;

            @Override protected void afterHookedMethod(MethodHookParam call) {
                if (!enabled || call.hasThrowable() || Looper.myLooper() != Looper.getMainLooper()
                        || !runtime.requiresEarlyObservation()) return;
                try {
                    View child = (View) call.args[0];
                    if (child.getParent() == call.thisObject && child.isAttachedToWindow())
                        runtime.viewAdded(child);
                } catch (RuntimeException | LinkageError failure) {
                    enabled = false;
                    report(failure);
                }
            }
        }
        var added = new Added();
        // Visibility also protects editing and normal rule evaluation if the add hook is unavailable.
        XC_MethodHook visibility = new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam call) {
                if (Looper.myLooper() != Looper.getMainLooper() || !active.getAsBoolean()) return;
                try {
                    Runnable recheck = runtime.beforeVisibility((View) call.thisObject, (int) call.args[0]);
                    if (recheck != null && added.enabled) call.setObjectExtra(RECHECK, recheck);
                } catch (RuntimeException | LinkageError failure) {
                    added.enabled = false;
                    report(failure);
                }
            }

            @Override protected void afterHookedMethod(MethodHookParam call) {
                if (!added.enabled || call.hasThrowable() || Looper.myLooper() != Looper.getMainLooper()
                        || !runtime.requiresEarlyObservation()) return;
                try {
                    if (call.getObjectExtra(RECHECK) instanceof Runnable recheck) recheck.run();
                } catch (RuntimeException | LinkageError failure) {
                    added.enabled = false;
                    report(failure);
                }
            }
        };
        try {
            if (XposedBridge.hookMethod(View.class.getMethod("setVisibility", int.class), visibility) == null)
                throw new IllegalStateException("Visibility observer unavailable");
            added.enabled = XposedBridge.hookMethod(
                    ViewGroup.class.getDeclaredMethod("dispatchViewAdded", View.class), added) != null;
            if (!added.enabled) throw new IllegalStateException("Addition observer unavailable");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            report(failure);
        }
    }

    private static void report(Throwable failure) {
        DiagnosticRuntime.failure(DiagnosticCodes.Code.HOOK_INSTALL, DiagnosticLevel.WARN,
                DiagnosticRole.TARGET, null, "WINDOW_HOOK_FAILED", failure);
    }
}
