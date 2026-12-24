package com.firesahc.xposed.godmodepro.manager

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DiagnosticExplanationTest {
    @Test fun selectorStatusControlsAdviceAndUnknownReasonsStayGeneric() {
        val row = JSONObject().put("reason", "ELEMENT_SELECTOR").put("status", "MATCHED")
        assertEquals("元素已匹配", explainDiagnostic(row)?.summary)
        assertTrue(explainDiagnostic(row.put("status", "AMBIGUOUS"))!!.action.contains("缩小"))
        assertFalse(explainDiagnostic(row.put("reason", "secretText"))!!.toString().contains("secretText"))
    }
}
