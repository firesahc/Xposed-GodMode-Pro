package com.firesahc.xposed.godmodepro.platform.xposed;

import android.os.Looper;
import android.view.View;

import com.firesahc.xposed.godmodepro.runtime.window.WindowRuntime;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticCodes;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticLevel;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticRole;
import com.firesahc.xposed.godmodepro.diagnostics.core.DiagnosticRuntime;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;

/** Only installed in the independent debug lab. Resolve AndroidX in the host class loader. */
public final class ListHooks {
    private ListHooks() {}

    public static void install(ClassLoader loader, WindowRuntime runtime) {
        try {
            String name = "androidx.recyclerview.widget.RecyclerView";
            Class<?> list = loader.loadClass(name);
            Class<?> holder = loader.loadClass(name + "$ViewHolder");
            Class<?> adapter = loader.loadClass(name + "$Adapter");
            Field root = holder.getField("itemView");
            Method type = holder.getMethod("getItemViewType");
            Method child = list.getMethod("getChildViewHolder", View.class);
            Method bind = adapter.getMethod("bindViewHolder", holder, int.class);
            Method detach = list.getDeclaredMethod("dispatchChildDetached", View.class);
            Method visibility = View.class.getMethod("setVisibility", int.class);
            XC_MethodHook observer = new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam call) {
                    if (Looper.myLooper() != Looper.getMainLooper()) return;
                    try {
                        if (call.method.equals(visibility)) runtime.hostVisibility((View) call.thisObject);
                        else runtime.beforeItemChange(call.method.equals(bind)
                                ? (View) root.get(call.args[0]) : (View) call.args[0]);
                    } catch (ReflectiveOperationException | RuntimeException failure) {
                        runtime.disableItems();
                    }
                }
            };
            XposedBridge.hookMethod(bind, observer);
            XposedBridge.hookMethod(detach, observer);
            XposedBridge.hookMethod(visibility, observer);
            runtime.enableItems(view -> {
                if (!list.isInstance(view.getParent())) return null;
                try {
                    Object owner = child.invoke(view.getParent(), view);
                    if (owner == null || root.get(owner) != view) throw new IllegalStateException();
                    return (Integer) type.invoke(owner);
                } catch (ReflectiveOperationException invalid) {
                    throw new IllegalStateException(invalid);
                }
            });
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            DiagnosticRuntime.failure(DiagnosticCodes.Code.HOOK_INSTALL, DiagnosticLevel.WARN,
                    DiagnosticRole.TARGET, null, "LIST_HOOK_UNAVAILABLE", unavailable);
        }
    }
}
