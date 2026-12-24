package com.firesahc.xposed.godmodepro.platform.xposed;

import android.app.Dialog;
import android.view.View;
import android.widget.PopupWindow;

import com.firesahc.xposed.godmodepro.runtime.window.WindowRuntime;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticCodes;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticLevel;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticRole;
import com.firesahc.xposed.godmodepro.diagnostics.core.DiagnosticRuntime;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/** Install in a selected target process only, never in the system or manager. */
public final class WindowHooks {
    private WindowHooks() {}

    private static volatile WindowRuntime target;
    private static boolean installed;

    public static synchronized void install(WindowRuntime runtime) {
        target = runtime;
        if (installed) return;
        installed = true;
        XC_MethodHook observer = new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                if (!param.hasThrowable()) target.onWindowShown(param.thisObject);
            }
        };
        hook(Dialog.class, "show", observer);
        hook(PopupWindow.class, "showAtLocation", View.class, int.class, int.class, int.class, observer);
        hook(PopupWindow.class, "showAsDropDown", View.class, observer);
        hook(PopupWindow.class, "showAsDropDown", View.class, int.class, int.class, observer);
        hook(PopupWindow.class, "showAsDropDown", View.class, int.class, int.class, int.class, observer);
    }

    private static void hook(Class<?> type, String method, Object... arguments) {
        try {
            XposedHelpers.findAndHookMethod(type, method, arguments);
        } catch (RuntimeException | LinkageError failure) {
            DiagnosticRuntime.failure(DiagnosticCodes.Code.HOOK_INSTALL, DiagnosticLevel.ERROR,
                    DiagnosticRole.TARGET, null, "WINDOW_HOOK_FAILED", failure);
        }
    }
}
