package com.firesahc.xposed.godmodepro.authority;

import com.firesahc.xposed.godmodepro.diagnostics.api.*;
import java.util.Set;
import java.util.UUID;

/** Only scalar observations and known labels cross the target trust boundary. */
final class TargetRecord {
    private static final Set<String> LABELS = Set.of("READY", "target", "applied", "EVALUATION",
            "MATCHED", "NOT_MATCHED", "INCOMPLETE", "AMBIGUOUS", "UNAVAILABLE", "INVALID_SNAPSHOT",
            "ACTIVITY", "DIALOG", "POPUP", "UNKNOWN", "ELEMENT_SELECTOR", "WINDOW_SELECTOR",
            "TREE_INCOMPLETE", "TITLE_PENDING", "KIND_UNKNOWN", "INSPECTION_FAILED", "CLOSE_FAILED",
            "EVALUATION_FAILED", "HIDDEN", "SKIPPED", "APPLY_FAILED", "RESTORED", "RESTORE_REQUESTED",
            "RESTORE_FAILED", "HOST_WRITE", "COMMAND_FAILED", "STALE_SELECTION", "PREVIEW_APPLIED",
            "PREVIEW_FAILED", "PREVIEW_CANCELLED", "CAPTURE_READY", "CAPTURE_REJECTED", "IMAGE_UNAVAILABLE",
            "WINDOW_HOOK_FAILED", "LIST_HOOK_UNAVAILABLE", "AUTHORITY_UNAVAILABLE", "SNAPSHOT_IGNORED",
            "SELECTION_CLEAR_FAILED", "TARGET_DISABLED", "UNSUPPORTED_RUNTIME");

    static DiagnosticEvent checked(DiagnosticEvent e, String source, String scope, String app) {
        if (e.role() != DiagnosticRole.TARGET || !e.frames().isEmpty() || e.traceRef() != null)
            throw new IllegalArgumentException();
        switch (e.code()) {
            case MODULE_INIT, HOOK_INSTALL, TARGET_REGISTER, LINK_LOST, LINK_RECOVERED, SNAPSHOT_APPLIED,
                    SNAPSHOT_REJECTED, EDIT_COMMAND, MATCH_WINDOW, MATCH_ELEMENT, EFFECT_APPLY, EFFECT_RESTORE,
                    WINDOW_ATTACH, WINDOW_DETACH, WINDOW_CLOSE_REQUESTED, WINDOW_CLOSE_OBSERVED, ITEM_REBIND,
                    OWNERSHIP_LOST, PIPELINE_DROP, PREVIEW_RESULT -> { }
            default -> throw new IllegalArgumentException();
        }
        for (String value : new String[]{e.reason(), e.status(), e.phase(), e.errorCode(), e.outcome()})
            if (value != null && !LABELS.contains(value)) throw new IllegalArgumentException();
        if (e.ruleRef() != null && !UUID.fromString(e.ruleRef()).toString().equals(e.ruleRef()))
            throw new IllegalArgumentException();
        return e.withSource(source).appRef(app).bootScope(scope).authorityId(scope).build();
    }
}
