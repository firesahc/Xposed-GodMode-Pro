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
import java.util.ArrayList;
import java.util.function.BooleanSupplier;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;

/** Installed on demand in the selected target process. Resolve AndroidX in its own class loader. */
public final class ListHooks {
    private static final String RECHECK = "godmodepro.rebindRecheck";

    private ListHooks() {}

    public static void install(ClassLoader loader, WindowRuntime runtime, BooleanSupplier active) {
        var installed = new ArrayList<XC_MethodHook.Unhook>(2);
        try {
            String name = "androidx.recyclerview.widget.RecyclerView";
            Class<?> list = loader.loadClass(name);
            Class<?> holder = loader.loadClass(name + "$ViewHolder");
            Class<?> adapter = loader.loadClass(name + "$Adapter");
            Field root = holder.getField("itemView");
            Method type = holder.getMethod("getItemViewType");
            Method position = holder.getMethod("getAdapterPosition");
            Method child = list.getMethod("getChildViewHolder", View.class);
            Method bind = adapter.getMethod("bindViewHolder", holder, int.class);
            Method detach = list.getDeclaredMethod("dispatchChildDetached", View.class);
            class Observer extends XC_MethodHook {
                boolean ready;

                @Override protected void beforeHookedMethod(MethodHookParam call) {
                    if (!ready || Looper.myLooper() != Looper.getMainLooper() || !active.getAsBoolean()) return;
                    try {
                        if (call.method.equals(bind)) {
                            Runnable after = runtime.beforeItemBind((View) root.get(call.args[0]));
                            if (after != null) call.setObjectExtra(RECHECK, after);
                        } else {
                            runtime.beforeItemChange((View) call.args[0]);
                        }
                    } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
                        disable(failure);
                    }
                }

                @Override protected void afterHookedMethod(MethodHookParam call) {
                    if (!ready || !call.method.equals(bind) || call.hasThrowable()
                            || Looper.myLooper() != Looper.getMainLooper() || !active.getAsBoolean()) return;
                    try {
                        if (call.getObjectExtra(RECHECK) instanceof Runnable after) after.run();
                    } catch (RuntimeException | LinkageError failure) {
                        disable(failure);
                    }
                }

                private void disable(Throwable failure) {
                    ready = false;
                    runtime.disableItems();
                    DiagnosticRuntime.failure(DiagnosticCodes.Code.HOOK_INSTALL, DiagnosticLevel.WARN,
                            DiagnosticRole.TARGET, null, "LIST_HOOK_UNAVAILABLE", failure);
                }
            }
            var observer = new Observer();
            for (Method method : new Method[]{bind, detach}) {
                var handle = XposedBridge.hookMethod(method, observer);
                if (handle == null) throw new IllegalStateException("List observer unavailable");
                installed.add(handle);
            }
            runtime.enableItems(new WindowRuntime.Items() {
                @Override public boolean isRoot(View view) {
                    return list.isInstance(view.getParent());
                }

                @Override public Integer viewType(View view) {
                    try {
                        Object owner = child.invoke(view.getParent(), view);
                        // Position is only a liveness check. It is never stored or used as identity.
                        if (owner == null || root.get(owner) != view || (int) position.invoke(owner) < 0)
                            return null;
                        return (Integer) type.invoke(owner);
                    } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
                        return null;
                    }
                }
            });
            observer.ready = true;
        } catch (ClassNotFoundException absent) {
            // No AndroidX RecyclerView in this host. Unique matching is still available.
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            for (var handle : installed) {
                try { handle.unhook(); }
                catch (RuntimeException | LinkageError ignored) { /* Observer remains inert. */ }
            }
            DiagnosticRuntime.failure(DiagnosticCodes.Code.HOOK_INSTALL, DiagnosticLevel.WARN,
                    DiagnosticRole.TARGET, null, "LIST_HOOK_UNAVAILABLE", unavailable);
        }
    }
}
