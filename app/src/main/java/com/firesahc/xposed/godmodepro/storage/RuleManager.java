package com.firesahc.xposed.godmodepro.storage;

import android.content.Context;

import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticCodes.Code;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticLevel;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticRole;
import com.firesahc.xposed.godmodepro.diagnostics.core.DiagnosticRuntime;
import com.firesahc.xposed.godmodepro.ipc.Discovery;
import com.firesahc.xposed.godmodepro.preview.PreviewRegion;
import com.firesahc.xposed.godmodepro.rule.ActiveRules;
import com.firesahc.xposed.godmodepro.rule.Rule;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** Local management API. Use off the UI thread, including discovery after a durable change. */
public final class RuleManager {
    public static final int MAX_PREVIEW_BYTES = 512 * 1024;

    public static boolean previewsEnabled(Context context) {
        return context.getSharedPreferences("editor", Context.MODE_PRIVATE).getBoolean("savePreviews", true);
    }

    public static void setPreviewsEnabled(Context context, boolean enabled) {
        context.getSharedPreferences("editor", Context.MODE_PRIVATE).edit().putBoolean("savePreviews", enabled).apply();
    }

    private final Context context;
    public RuleManager(Context context) { this.context = context.getApplicationContext(); }

    public record Entry(Rule rule, boolean enabled, boolean hasPreview) {
        public Entry(Rule rule, boolean enabled) {
            this(rule, enabled, false);
        }

        static Entry read(String app, String encoded, Map<String, Boolean> overrides) {
            return read(app, encoded, overrides, Set.of());
        }

        static Entry read(String app, String encoded, Map<String, Boolean> overrides, Set<String> previews) {
            Rule rule = ActiveRules.decode(encoded);
            if (!app.equals(rule.packageName())) throw new IllegalStateException("Rule package mismatch");
            return new Entry(rule, overrides.getOrDefault(rule.id(), true), previews.contains(rule.id()));
        }

        void verify(List<String> snapshot, Map<String, Boolean> overrides) {
            if (!ActiveRules.decodeSnapshot(rule.packageName(), snapshot).contains(rule)
                    || enabled != overrides.getOrDefault(rule.id(), true))
                throw new IllegalStateException("Rule has changed");
        }
    }

    public List<Entry> list() {
        return RuleStorageService.store(context).list();
    }

    public record Preview(byte[] webp, PreviewRegion region) {}

    /** Optional, already validated WebP. A late capture cannot recreate a deleted rule. */
    public boolean attachPreview(Rule rule, byte[] webp, PreviewRegion region) {
        if (region == null || webp == null || webp.length == 0 || webp.length > MAX_PREVIEW_BYTES) return false;
        return RuleStorageService.store(context).attachPreview(rule, webp, region);
    }

    /** Returns only the requested image, never populates the runtime snapshot. */
    public Preview preview(Rule rule) {
        return RuleStorageService.store(context).preview(rule);
    }

    public boolean setEnabled(Entry entry, boolean enabled) { return change(entry, enabled); }
    public boolean delete(Entry entry) { return change(entry, null); }

    // A false result means saved locally but notification of the running authority failed.
    private boolean change(Entry entry, Boolean enabled) {
        String phase = enabled == null ? "DELETE" : enabled ? "ENABLE" : "DISABLE";
        try {
            RuleStorageService.store(context).change(entry, enabled);
        } catch (RuntimeException failure) {
            report(entry, Code.MANAGER_CHANGE, phase, "FAILED", DiagnosticLevel.ERROR);
            throw failure;
        }
        report(entry, Code.MANAGER_CHANGE, phase, "COMMITTED", DiagnosticLevel.INFO);
        try {
            Discovery.connect(context).refreshRules(entry.rule.packageName(), entry.rule.id());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            report(entry, Code.REFRESH_REQUESTED, phase, "INTERRUPTED", DiagnosticLevel.WARN);
            return false;
        } catch (Exception unavailable) {
            report(entry, Code.REFRESH_REQUESTED, phase, "UNAVAILABLE", DiagnosticLevel.WARN);
            return false;
        }
        report(entry, Code.REFRESH_REQUESTED, phase, "SENT", DiagnosticLevel.INFO);
        return true;
    }

    private static void report(Entry entry, Code code, String phase, String outcome, DiagnosticLevel level) {
        Rule rule = entry == null ? null : entry.rule();
        String id = rule == null ? null : rule.id();
        DiagnosticRuntime.emit(code, level, DiagnosticRole.MANAGER, rule == null ? null : rule.packageName(),
                b -> b.ruleRef(id).phase(phase).outcome(outcome));
    }
}
