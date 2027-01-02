package com.firesahc.xposed.godmodepro.diagnostics.api;

import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import java.util.regex.Pattern;

import static com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticCodes.Code.*;
import static com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticField.*;
import static com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticRole.*;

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

    private static final Map<Code, Map<DiagnosticRole, Contract>> CONTRACTS = new EnumMap<>(Code.class);
    private static final Pattern FRAME = Pattern.compile(
            "com[.]firesahc[.]xposed[.]godmodepro[.][A-Za-z0-9_$.]+#([A-Za-z0-9_$]+|<init>|<clinit>)");

    private static final class Contract {
        final EnumSet<DiagnosticField> fields = EnumSet.noneOf(DiagnosticField.class);
        final Map<DiagnosticField, Set<String>> labels = new EnumMap<>(DiagnosticField.class);

        Contract labels(DiagnosticField field, String... values) {
            fields.add(field);
            labels.put(field, Set.of(values));
            return this;
        }

        void check(DiagnosticField field, Object value) {
            if (value == null) return;
            if (!fields.contains(field) || (labels.containsKey(field) && !labels.get(field).contains(value)))
                throw new IllegalArgumentException("invalid diagnostic field " + field);
        }
    }

    private static Contract allow(Code code, DiagnosticRole role, DiagnosticField... fields) {
        Contract contract = new Contract();
        Collections.addAll(contract.fields, fields);
        // Authority stamps every remote record and supplies the registered target package.
        if (role != MANAGER) contract.fields.add(AUTHORITY_ID);
        if (role == TARGET) {
            contract.fields.add(APP_REF);
            contract.fields.add(REVISION); // Stamped by DiagnosticRuntime after snapshot installation.
        }
        CONTRACTS.computeIfAbsent(code, ignored -> new EnumMap<>(DiagnosticRole.class)).put(role, contract);
        return contract;
    }

    static {
        allow(MODULE_INIT, MANAGER, APP_REF).labels(PHASE, "manager");
        allow(MODULE_INIT, SYSTEM, APP_REF).labels(ERROR_CODE, "SYSTEM_ENDPOINT_UNAVAILABLE", "UNSUPPORTED_RUNTIME");
        allow(MODULE_INIT, TARGET).labels(ERROR_CODE, "TARGET_DISABLED", "UNSUPPORTED_RUNTIME",
                "TARGET_IDENTITY_MISMATCH", "TARGET_CONTEXT_UNAVAILABLE", "TARGET_APPLICATION_UNAVAILABLE");
        allow(HOOK_INSTALL, TARGET, COUNT, FIRST_NS, LAST_NS)
                .labels(ERROR_CODE, "WINDOW_HOOK_FAILED", "LIST_HOOK_UNAVAILABLE");
        allow(TARGET_REGISTER, SYSTEM, APP_REF).labels(PHASE, "authority");
        allow(TARGET_REGISTER, TARGET).labels(PHASE, "READY", "target");
        allow(LINK_LOST, SYSTEM, APP_REF).labels(ERROR_CODE, "TARGET_UNAVAILABLE");
        allow(LINK_LOST, TARGET).labels(ERROR_CODE, "AUTHORITY_UNAVAILABLE");
        allow(LINK_RECOVERED, SYSTEM, APP_REF);
        allow(LINK_RECOVERED, TARGET);
        allow(SNAPSHOT_LOAD, SYSTEM, APP_REF, REVISION, COUNT, DURATION_US);
        allow(SNAPSHOT_PUBLISHED, SYSTEM, APP_REF, TRACE_REF, REVISION);
        allow(SNAPSHOT_APPLIED, TARGET, REVISION, COUNT).labels(OUTCOME, "applied");
        allow(SNAPSHOT_REJECTED, TARGET, REVISION).labels(REASON, "INVALID_SNAPSHOT")
                .labels(ERROR_CODE, "SNAPSHOT_IGNORED");
        for (Code code : new Code[]{STORAGE_COMMITTED, STORAGE_REPLAYED})
            allow(code, MANAGER, APP_REF, RULE_REF, TRACE_REF).labels(PHASE, "SAVE", "UNDO");
        allow(STORAGE_FAILED, MANAGER, APP_REF, RULE_REF, TRACE_REF).labels(PHASE, "SAVE", "UNDO", "LOAD");
        allow(STORAGE_FAILED, SYSTEM, APP_REF, DURATION_US).labels(ERROR_CODE, "STORAGE_NOT_READY")
                .labels(PHASE, "BIND", "TRANSACT", "VALIDATE");
        for (Code code : new Code[]{COMMIT_BEGIN, COMMIT_CONFIRMED, COMMIT_UNCONFIRMED})
            allow(code, SYSTEM, APP_REF, TRACE_REF);
        allow(GRANT_OPEN, SYSTEM, APP_REF);
        allow(GRANT_REVOKE, SYSTEM, APP_REF);
        allow(EDIT_COMMAND, TARGET, WINDOW_SEQ).labels(OUTCOME, "COMMAND_FAILED", "STALE_SELECTION",
                "PREVIEW_APPLIED", "PREVIEW_FAILED", "PREVIEW_CANCELLED", "CAPTURE_READY",
                "CAPTURE_REJECTED", "IMAGE_UNAVAILABLE");
        allow(EDIT_COMMAND, MANAGER, APP_REF, RULE_REF, TRACE_REF)
                .labels(PHASE, "SAVE", "UNDO").labels(OUTCOME, "REQUESTED");
        allow(EDIT_REPLY, MANAGER, APP_REF, RULE_REF, TRACE_REF)
                .labels(PHASE, "SAVE", "UNDO").labels(OUTCOME, "CONFIRMED", "UNCONFIRMED", "ERROR");
        allow(PREVIEW_RESULT, MANAGER, APP_REF, RULE_REF, TRACE_REF).labels(PHASE, "SAVE")
                .labels(OUTCOME, "NO_IMAGE", "ENCODE_FAILED", "TOO_LARGE", "ATTACHED", "REJECTED", "FAILED");
        allow(MANAGER_CHANGE, MANAGER, APP_REF, RULE_REF).labels(PHASE, "DELETE", "ENABLE", "DISABLE")
                .labels(OUTCOME, "FAILED", "COMMITTED");
        allow(REFRESH_REQUESTED, MANAGER, APP_REF, RULE_REF).labels(PHASE, "DELETE", "ENABLE", "DISABLE")
                .labels(OUTCOME, "INTERRUPTED", "UNAVAILABLE", "SENT");
        String[] statuses = {"MATCHED", "NOT_MATCHED", "INCOMPLETE", "AMBIGUOUS", "UNAVAILABLE"};
        allow(MATCH_WINDOW, TARGET, WINDOW_SEQ, RULE_REF, COUNT, DURATION_US, FIRST_NS, LAST_NS)
                .labels(STATUS, statuses).labels(PHASE, "EVALUATION")
                .labels(REASON, "WINDOW_SELECTOR", "TREE_INCOMPLETE", "TITLE_PENDING", "KIND_UNKNOWN",
                        "INSPECTION_FAILED", "CLOSE_FAILED", "EVALUATION_FAILED");
        allow(MATCH_ELEMENT, TARGET, WINDOW_SEQ, RULE_REF, COUNT, FIRST_NS, LAST_NS)
                .labels(STATUS, statuses).labels(REASON, "ELEMENT_SELECTOR");
        for (Code code : new Code[]{WINDOW_ATTACH, WINDOW_DETACH, WINDOW_CLOSE_REQUESTED, WINDOW_CLOSE_OBSERVED})
            allow(code, TARGET, WINDOW_SEQ).labels(STATUS, "ACTIVITY", "DIALOG", "POPUP", "UNKNOWN");
        allow(ITEM_REBIND, TARGET, WINDOW_SEQ, COUNT);
        allow(EFFECT_APPLY, TARGET, WINDOW_SEQ, COUNT).labels(OUTCOME, "HIDDEN", "SKIPPED", "APPLY_FAILED");
        allow(EFFECT_RESTORE, TARGET, WINDOW_SEQ, COUNT).labels(ERROR_CODE, "SELECTION_CLEAR_FAILED")
                .labels(OUTCOME, "RESTORED", "RESTORE_REQUESTED", "RESTORE_FAILED");
        allow(OWNERSHIP_LOST, TARGET, WINDOW_SEQ, COUNT).labels(OUTCOME, "HOST_WRITE");
        String[] drops = {"UNKNOWN_GENERATION", "EXPIRED", "FULL", "EVICTED", "TOO_LARGE", "BUSY",
                "STALE", "INVALID", "DISABLED", "UNKNOWN_DELIVERY", "UNAVAILABLE", "CHECKPOINT_FAILED"};
        allow(PIPELINE_DROP, TARGET, COUNT).labels(REASON, drops);
        allow(PIPELINE_DROP, MANAGER, COUNT).labels(REASON, drops);
        allow(PIPELINE_DROP, SYSTEM, COUNT, FIRST_NS, LAST_NS).labels(REASON, Stream.concat(Stream.of(drops),
                Stream.of("CHECKPOINT_TIMEOUT", "CHECKPOINT_REJECTED", "CHECKPOINT_UNAVAILABLE", "CHECKPOINT_STALE"))
                .toArray(String[]::new));
        allow(PIPELINE_RECOVER, SYSTEM);
        allow(STORE_REPAIR, MANAGER, APP_REF).labels(ERROR_CODE, "STORE_INIT_FAILED");
        allow(MANAGER_UNCAUGHT, MANAGER, ERROR_CODE, FRAMES);
    }

    public static EnumSet<DiagnosticField> allowedFields(Code code) {
        if (code == null) throw new IllegalArgumentException("code is required");
        EnumSet<DiagnosticField> result = EnumSet.noneOf(DiagnosticField.class);
        for (Contract contract : CONTRACTS.get(code).values()) result.addAll(contract.fields);
        return result;
    }

    public static void validate(DiagnosticEvent event) {
        if (event == null) throw new IllegalArgumentException("event is required");
        Contract contract = CONTRACTS.get(event.code()).get(event.role());
        if (contract == null) throw new IllegalArgumentException("invalid diagnostic role");
        contract.check(APP_REF, event.appRef());
        contract.check(RULE_REF, event.ruleRef());
        contract.check(TRACE_REF, event.traceRef());
        contract.check(REASON, event.reason());
        contract.check(OUTCOME, event.outcome());
        contract.check(AUTHORITY_ID, event.authorityId());
        contract.check(REVISION, event.revision());
        contract.check(WINDOW_SEQ, event.windowSeq());
        contract.check(EDIT_SEQ, event.editSeq());
        contract.check(COUNT, event.count());
        contract.check(DURATION_US, event.durationUs());
        contract.check(FIRST_NS, event.firstNs());
        contract.check(LAST_NS, event.lastNs());
        contract.check(ERROR_CODE, event.errorCode());
        contract.check(PHASE, event.phase());
        contract.check(STATUS, event.status());
        if ((event.firstNs() == null) != (event.lastNs() == null)
                || (event.firstNs() != null && event.firstNs() > event.lastNs()))
            throw new IllegalArgumentException("invalid diagnostic interval");
        if (event.code() == MANAGER_UNCAUGHT && event.errorCode() != null
                && !event.errorCode().matches("[A-Za-z_$][A-Za-z0-9_$]*"))
            throw new IllegalArgumentException("invalid crash type");
        for (String frame : event.frames()) {
            contract.check(FRAMES, frame);
            if (!FRAME.matcher(frame).matches()) throw new IllegalArgumentException("invalid crash frame");
        }
    }
}
