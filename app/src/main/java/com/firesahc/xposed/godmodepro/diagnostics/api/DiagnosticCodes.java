package com.firesahc.xposed.godmodepro.diagnostics.api;

import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;

public final class DiagnosticCodes {
    public enum Category { LIFECYCLE, CONNECTION, STORAGE, SNAPSHOT, EDIT, MATCHING, EFFECT, RECOVERY, PIPELINE }

    public enum Code {
        MODULE_INIT("module.init", Category.LIFECYCLE, DiagnosticLevel.INFO),
        HOOK_INSTALL("hook.install", Category.LIFECYCLE, DiagnosticLevel.INFO),
        TARGET_REGISTER("target.register", Category.CONNECTION, DiagnosticLevel.INFO),
        LINK_LOST("link.lost", Category.CONNECTION, DiagnosticLevel.WARN),
        LINK_RECOVERED("link.recovered", Category.CONNECTION, DiagnosticLevel.INFO),
        SNAPSHOT_LOAD("snapshot.load", Category.SNAPSHOT, DiagnosticLevel.INFO),
        SNAPSHOT_PUBLISHED("snapshot.published", Category.SNAPSHOT, DiagnosticLevel.INFO),
        SNAPSHOT_APPLIED("snapshot.applied", Category.SNAPSHOT, DiagnosticLevel.INFO),
        SNAPSHOT_REJECTED("snapshot.rejected", Category.SNAPSHOT, DiagnosticLevel.WARN),
        STORAGE_COMMITTED("storage.committed", Category.STORAGE, DiagnosticLevel.INFO),
        STORAGE_REPLAYED("storage.replayed", Category.STORAGE, DiagnosticLevel.INFO),
        STORAGE_FAILED("storage.failed", Category.STORAGE, DiagnosticLevel.ERROR),
        COMMIT_BEGIN("commit.begin", Category.EDIT, DiagnosticLevel.INFO),
        COMMIT_CONFIRMED("commit.confirmed", Category.EDIT, DiagnosticLevel.INFO),
        COMMIT_UNCONFIRMED("commit.unconfirmed", Category.EDIT, DiagnosticLevel.WARN),
        EDIT_COMMAND("edit.command", Category.EDIT, DiagnosticLevel.INFO),
        EDIT_REPLY("edit.reply", Category.EDIT, DiagnosticLevel.INFO),
        MANAGER_CHANGE("manager.change", Category.EDIT, DiagnosticLevel.INFO),
        PREVIEW_RESULT("preview.result", Category.EDIT, DiagnosticLevel.INFO),
        REFRESH_REQUESTED("refresh.requested", Category.SNAPSHOT, DiagnosticLevel.INFO),
        GRANT_OPEN("grant.open", Category.EDIT, DiagnosticLevel.INFO),
        GRANT_REVOKE("grant.revoke", Category.EDIT, DiagnosticLevel.INFO),
        MATCH_WINDOW("match.window", Category.MATCHING, DiagnosticLevel.DEBUG),
        MATCH_ELEMENT("match.element", Category.MATCHING, DiagnosticLevel.DEBUG),
        EFFECT_APPLY("effect.apply", Category.EFFECT, DiagnosticLevel.INFO),
        EFFECT_RESTORE("effect.restore", Category.EFFECT, DiagnosticLevel.INFO),
        WINDOW_ATTACH("window.attach", Category.LIFECYCLE, DiagnosticLevel.INFO),
        WINDOW_DETACH("window.detach", Category.LIFECYCLE, DiagnosticLevel.INFO),
        WINDOW_CLOSE_REQUESTED("window.close.requested", Category.EFFECT, DiagnosticLevel.INFO),
        WINDOW_CLOSE_OBSERVED("window.close.observed", Category.EFFECT, DiagnosticLevel.INFO),
        ITEM_REBIND("item.rebind", Category.EFFECT, DiagnosticLevel.DEBUG),
        OWNERSHIP_LOST("ownership.lost", Category.RECOVERY, DiagnosticLevel.WARN),
        PIPELINE_DROP("pipeline.drop", Category.PIPELINE, DiagnosticLevel.WARN),
        PIPELINE_RECOVER("pipeline.recover", Category.PIPELINE, DiagnosticLevel.INFO),
        STORE_REPAIR("store.repair", Category.RECOVERY, DiagnosticLevel.WARN),
        MANAGER_UNCAUGHT("manager.uncaught", Category.RECOVERY, DiagnosticLevel.ERROR);

        private final String wireName;
        private final Category category;
        private final DiagnosticLevel minimumLevel;

        Code(String wireName, Category category, DiagnosticLevel minimumLevel) {
            this.wireName = wireName;
            this.category = category;
            this.minimumLevel = minimumLevel;
        }

        public String wireName() { return wireName; }
        public Category category() { return category; }
        public DiagnosticLevel minimumLevel() { return minimumLevel; }
    }

    private static final Map<String, Code> BY_NAME;

    static {
        Map<String, Code> values = new HashMap<>();
        for (Code code : Code.values()) values.put(code.wireName(), code);
        BY_NAME = Collections.unmodifiableMap(values);
    }

    private DiagnosticCodes() {}

    public static Code fromWireName(String name) {
        Code code = BY_NAME.get(name);
        if (code == null) throw new IllegalArgumentException("unknown event code");
        return code;
    }

    public static EnumSet<DiagnosticField> allowedFields(Code code) {
        if (code == null) throw new IllegalArgumentException("code is required");
        return EnumSet.allOf(DiagnosticField.class);
    }
}
