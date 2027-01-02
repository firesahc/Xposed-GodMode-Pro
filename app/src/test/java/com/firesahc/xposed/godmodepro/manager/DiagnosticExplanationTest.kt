package com.firesahc.xposed.godmodepro.manager

import com.firesahc.xposed.godmodepro.manager.DiagnosticExplanation.*
import com.firesahc.xposed.godmodepro.diagnostics.store.LogFilter
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DiagnosticExplanationTest {
    @Test fun restoredFiltersUseProtocolValuesAndRejectUnsupportedSelections() {
        assertEquals(LogFilter("TARGET", "WARN", "text", 360), diagnosticFilter("TARGET", "WARN", "text", 360))
        assertEquals(LogFilter("", "", "q".repeat(128), 30), diagnosticFilter("3", "bogus", "q".repeat(200), -1))
        assertEquals(0, diagnosticFilter("SYSTEM", "", "", 0).minutes)
    }

    @Test fun selectorStatusControlsAdviceAndUnknownReasonsStayGeneric() {
        val row = JSONObject().put("reason", "ELEMENT_SELECTOR").put("status", "MATCHED")
        assertEquals(ELEMENT_MATCHED, explainDiagnostic(row))
        assertEquals(ELEMENT_AMBIGUOUS, explainDiagnostic(row.put("status", "AMBIGUOUS")))
        assertEquals(WINDOW_AMBIGUOUS, explainDiagnostic(row.put("reason", "WINDOW_SELECTOR")))
        assertEquals(WINDOW_MATCH_UNKNOWN, explainDiagnostic(row.put("status", "unknown")))
        assertEquals(UNKNOWN_REASON, explainDiagnostic(row.put("reason", "secretText")))
    }

    @Test fun deliveryOutcomeUsesReasonThenOutcomeThenErrorCode() {
        val row = JSONObject().put("event", "pipeline.drop").put("errorCode", "BUSY")
        assertEquals(QUEUE_BUSY, explainDiagnostic(row))
        assertEquals(SYNC_TIMEOUT, explainDiagnostic(row.put("outcome", "CHECKPOINT_TIMEOUT")))
        assertEquals(POLICY_CHANGED, explainDiagnostic(row.put("reason", "DISABLED")))
        assertEquals(DELIVERY_UNKNOWN, explainDiagnostic(row.put("reason", "secretText")))
        assertNull(explainDiagnostic(JSONObject().put("event", "unknown")))
    }
}
