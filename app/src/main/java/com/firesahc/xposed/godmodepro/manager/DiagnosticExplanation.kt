package com.firesahc.xposed.godmodepro.manager

import androidx.annotation.StringRes
import com.firesahc.xposed.godmodepro.R
import com.firesahc.xposed.godmodepro.manager.DiagnosticExplanation.*
import org.json.JSONObject

internal enum class DiagnosticExplanation(@StringRes val summary: Int, @StringRes val action: Int) {
    POLICY_PENDING(R.string.diagnostic_policy_pending_summary, R.string.diagnostic_policy_pending_action),
    EXPIRED(R.string.diagnostic_expired_summary, R.string.diagnostic_expired_action),
    QUEUE_BUSY(R.string.diagnostic_queue_busy_summary, R.string.diagnostic_queue_busy_action),
    INVALID_RECORD(R.string.diagnostic_invalid_record_summary, R.string.diagnostic_invalid_record_action),
    POLICY_CHANGED(R.string.diagnostic_policy_changed_summary, R.string.diagnostic_policy_changed_action),
    SYNC_FAILED(R.string.diagnostic_sync_failed_summary, R.string.diagnostic_sync_failed_action),
    SYNC_TIMEOUT(R.string.diagnostic_sync_timeout_summary, R.string.diagnostic_sync_timeout_action),
    SYNC_REJECTED(R.string.diagnostic_sync_rejected_summary, R.string.diagnostic_sync_rejected_action),
    SYNC_UNAVAILABLE(R.string.diagnostic_sync_unavailable_summary, R.string.diagnostic_sync_unavailable_action),
    SYNC_STALE(R.string.diagnostic_sync_stale_summary, R.string.diagnostic_sync_stale_action),
    DELIVERY_UNKNOWN(R.string.diagnostic_delivery_unknown_summary, R.string.diagnostic_delivery_unknown_action),
    WINDOW_MATCHED(R.string.diagnostic_window_matched_summary, R.string.diagnostic_selector_matched_action),
    ELEMENT_MATCHED(R.string.diagnostic_element_matched_summary, R.string.diagnostic_selector_matched_action),
    WINDOW_NOT_MATCHED(R.string.diagnostic_window_not_matched_summary, R.string.diagnostic_window_not_matched_action),
    ELEMENT_NOT_MATCHED(R.string.diagnostic_element_not_matched_summary, R.string.diagnostic_element_not_matched_action),
    WINDOW_AMBIGUOUS(R.string.diagnostic_window_ambiguous_summary, R.string.diagnostic_selector_ambiguous_action),
    ELEMENT_AMBIGUOUS(R.string.diagnostic_element_ambiguous_summary, R.string.diagnostic_selector_ambiguous_action),
    WINDOW_INCOMPLETE(R.string.diagnostic_window_incomplete_summary, R.string.diagnostic_selector_incomplete_action),
    ELEMENT_INCOMPLETE(R.string.diagnostic_element_incomplete_summary, R.string.diagnostic_selector_incomplete_action),
    WINDOW_MATCH_UNKNOWN(R.string.diagnostic_window_match_unknown_summary, R.string.diagnostic_selector_match_unknown_action),
    ELEMENT_MATCH_UNKNOWN(R.string.diagnostic_element_match_unknown_summary, R.string.diagnostic_selector_match_unknown_action),
    TREE_INCOMPLETE(R.string.diagnostic_tree_incomplete_summary, R.string.diagnostic_tree_incomplete_action),
    TITLE_PENDING(R.string.diagnostic_title_pending_summary, R.string.diagnostic_title_pending_action),
    KIND_UNKNOWN(R.string.diagnostic_kind_unknown_summary, R.string.diagnostic_kind_unknown_action),
    INSPECTION_FAILED(R.string.diagnostic_inspection_failed_summary, R.string.diagnostic_inspection_failed_action),
    CLOSE_FAILED(R.string.diagnostic_close_failed_summary, R.string.diagnostic_close_failed_action),
    EVALUATION_FAILED(R.string.diagnostic_evaluation_failed_summary, R.string.diagnostic_evaluation_failed_action),
    INVALID_SNAPSHOT(R.string.diagnostic_invalid_snapshot_summary, R.string.diagnostic_invalid_snapshot_action),
    STRUCTURE_CHANGED(R.string.diagnostic_structure_changed_summary, R.string.diagnostic_structure_changed_action),
    SERVICE_UNAVAILABLE(R.string.diagnostic_service_unavailable_summary, R.string.diagnostic_service_unavailable_action),
    HOST_CONTROL(R.string.diagnostic_host_control_summary, R.string.diagnostic_host_control_action),
    APPLY_FAILED(R.string.diagnostic_apply_failed_summary, R.string.diagnostic_apply_failed_action),
    RESTORE_FAILED(R.string.diagnostic_restore_failed_summary, R.string.diagnostic_restore_failed_action),
    UNKNOWN_REASON(R.string.diagnostic_unknown_reason_summary, R.string.diagnostic_unknown_reason_action),
    MANAGER_CRASH(R.string.diagnostic_manager_crash_summary, R.string.diagnostic_manager_crash_action),
    COMMIT_UNCONFIRMED(R.string.diagnostic_commit_unconfirmed_summary, R.string.diagnostic_commit_unconfirmed_action)
}

internal fun explainDiagnostic(row: JSONObject): DiagnosticExplanation? {
    val reason = row.optString("reason")
    val code = reason.ifEmpty { row.optString("outcome") }.ifEmpty { row.optString("errorCode") }
    if (row.optString("event") == "pipeline.drop") return when (code) {
        "UNKNOWN_GENERATION" -> POLICY_PENDING
        "EXPIRED" -> EXPIRED
        "FULL", "EVICTED", "BUSY" -> QUEUE_BUSY
        "TOO_LARGE", "INVALID" -> INVALID_RECORD
        "STALE", "DISABLED" -> POLICY_CHANGED
        "CHECKPOINT_FAILED" -> SYNC_FAILED
        "CHECKPOINT_TIMEOUT" -> SYNC_TIMEOUT
        "CHECKPOINT_REJECTED" -> SYNC_REJECTED
        "CHECKPOINT_UNAVAILABLE" -> SYNC_UNAVAILABLE
        "CHECKPOINT_STALE" -> SYNC_STALE
        else -> DELIVERY_UNKNOWN
    }
    return when (code) {
        "WINDOW_SELECTOR", "ELEMENT_SELECTOR" -> {
            val window = code == "WINDOW_SELECTOR"
            when (row.optString("status")) {
                "MATCHED" -> if (window) WINDOW_MATCHED else ELEMENT_MATCHED
                "NOT_MATCHED" -> if (window) WINDOW_NOT_MATCHED else ELEMENT_NOT_MATCHED
                "AMBIGUOUS" -> if (window) WINDOW_AMBIGUOUS else ELEMENT_AMBIGUOUS
                "INCOMPLETE" -> if (window) WINDOW_INCOMPLETE else ELEMENT_INCOMPLETE
                else -> if (window) WINDOW_MATCH_UNKNOWN else ELEMENT_MATCH_UNKNOWN
            }
        }
        "TREE_INCOMPLETE" -> TREE_INCOMPLETE
        "TITLE_PENDING" -> TITLE_PENDING
        "KIND_UNKNOWN" -> KIND_UNKNOWN
        "INSPECTION_FAILED" -> INSPECTION_FAILED
        "CLOSE_FAILED" -> CLOSE_FAILED
        "EVALUATION_FAILED" -> EVALUATION_FAILED
        "INVALID_SNAPSHOT" -> INVALID_SNAPSHOT
        "PATH_MISSING", "STRUCTURE_CHANGED" -> STRUCTURE_CHANGED
        "BINDER_UNAVAILABLE", "AUTHORITY_UNAVAILABLE", "TARGET_UNAVAILABLE", "STORAGE_NOT_READY" ->
            SERVICE_UNAVAILABLE
        "OWNER_LOST", "HOST_RESTORED", "HOST_WRITE" -> HOST_CONTROL
        "APPLY_FAILED" -> APPLY_FAILED
        "RESTORE_FAILED" -> RESTORE_FAILED
        else -> when {
            reason.isNotEmpty() -> UNKNOWN_REASON
            row.optString("event") == "manager.uncaught" -> MANAGER_CRASH
            row.optString("event") == "commit.unconfirmed" -> COMMIT_UNCONFIRMED
            else -> null
        }
    }
}
