package com.firesahc.xposed.godmodepro.manager;

import android.app.Application;

import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticCodes;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticLevel;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticRole;
import com.firesahc.xposed.godmodepro.diagnostics.core.DiagnosticRuntime;
import com.firesahc.xposed.godmodepro.diagnostics.store.CrashJournal;
import com.firesahc.xposed.godmodepro.diagnostics.store.DiagnosticsStore;

/** Disk initialization and recovery run off the manager main thread. */
public final class GodModeApplication extends Application {
    @Override public void onCreate() {
        super.onCreate();
        CrashJournal.Startup startup = CrashJournal.installEarly();
        new Thread(() -> initializeDiagnostics(startup), "manager-diagnostics").start();
    }

    private void initializeDiagnostics(CrashJournal.Startup startup) {
        try {
            DiagnosticsStore store = DiagnosticsStore.install(this);
            DiagnosticRuntime.install(store.sink());
            startup.attach(store);
            DiagnosticRuntime.emit(DiagnosticCodes.Code.MODULE_INIT, DiagnosticLevel.INFO,
                    DiagnosticRole.MANAGER, getPackageName(), b -> b.phase("manager"));
        } catch (Exception ignored) {
            DiagnosticRuntime.failure(DiagnosticCodes.Code.STORE_REPAIR, DiagnosticLevel.ERROR,
                    DiagnosticRole.MANAGER, getPackageName(), "STORE_INIT_FAILED", null);
        }
    }
}
