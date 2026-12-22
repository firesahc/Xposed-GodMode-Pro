package com.firesahc.xposed.godmodepro.storage;

import android.content.Context;

import com.firesahc.xposed.godmodepro.ipc.Discovery;
import com.firesahc.xposed.godmodepro.rule.RuleDefinition;
import java.util.List;
import java.util.Map;

/** Local management API. Use off the UI thread, including discovery after a durable change. */
public final class RuleManager {
    private final Context context;
    public RuleManager(Context context) { this.context = context.getApplicationContext(); }

    public record Entry(RuleDefinition rule, boolean enabled) {
        static Entry read(String app, String encoded, Map<String, Boolean> overrides) {
            RuleDefinition rule = RuleDefinition.decode(encoded);
            if (!app.equals(rule.packageName())) throw new IllegalStateException("Rule package mismatch");
            return new Entry(rule, overrides.getOrDefault(rule.id(), true));
        }

        void verify(List<String> snapshot, Map<String, Boolean> overrides) {
            if (!snapshot.contains(rule.encode()) || enabled != overrides.getOrDefault(rule.id(), true))
                throw new IllegalStateException("Rule has changed");
        }
    }

    public List<Entry> list() {
        return RuleStorageService.store(context).list();
    }

    public boolean setEnabled(Entry entry, boolean enabled) { return change(entry, enabled); }
    public boolean delete(Entry entry) { return change(entry, null); }

    // A false result means saved locally but notification of the running authority failed.
    private boolean change(Entry entry, Boolean enabled) {
        RuleStorageService.store(context).change(entry, enabled);
        try {
            Discovery.connect(context).refreshRules(entry.rule.packageName(), entry.rule.id());
            return true;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception unavailable) {
            return false;
        }
    }
}
