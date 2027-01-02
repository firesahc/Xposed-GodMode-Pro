package com.firesahc.xposed.godmodepro.manager

import com.firesahc.xposed.godmodepro.backup.RuleArchive
import com.firesahc.xposed.godmodepro.backup.RuleImportPlanner
import com.firesahc.xposed.godmodepro.rule.Rule
import com.firesahc.xposed.godmodepro.storage.RuleManager
import com.firesahc.xposed.godmodepro.storage.RuleManager.Delivery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.UUID

class RuleResultsTest {
    @Test fun singleToggleIsQuietButDeletionAndBatchChangesKeepTheirIdentity() {
        for (enabled in listOf(false, true)) {
            val toggle = RuleChange.SetEnabled(enabled)
            assertNull(toggle.applied(1, false, false, Delivery.SENT))
            assertEquals(RuleNotice.Applied(toggle, 2), toggle.applied(2, true, false, Delivery.NONE))
        }
        for (all in listOf(false, true)) {
            val delete = RuleChange.Delete(all)
            assertEquals(RuleNotice.Applied(delete, 1), delete.applied(1, false, false, Delivery.SENT))
        }
    }

    @Test fun refreshFailureTakesPriorityOverPendingDelivery() {
        val change = RuleChange.SetEnabled(true)
        for (delivery in Delivery.values()) {
            assertEquals(RuleNotice.Status.RELOAD, change.applied(1, false, true, delivery))
        }
        for (delivery in listOf(Delivery.PENDING, Delivery.PARTIAL)) {
            assertEquals(RuleNotice.Status.PENDING, change.applied(1, false, false, delivery))
        }
    }

    @Test fun importSummaryKeepsAppliedCountsPreviewWritesAndDeliverySeparate() {
        val pkg = "test.app"
        val window = Rule.WindowSelector(Rule.Kind.ACTIVITY, "$pkg/.Main", null, null, null, null)
        fun row(name: String) = RuleArchive.Row(
            Rule.ElementRule(UUID.randomUUID().toString(), pkg, window, null,
                Rule.ElementSelector("TextView", "$pkg:id/$name", null, null, null, null), Rule.Target.ELEMENT),
            true, null)
        val rows = listOf(row("new"), row("changed"), row("kept"))
        val local = listOf(RuleManager.Entry(rows[1].rule(), false, false),
            RuleManager.Entry(rows[2].rule(), true, false))
        val archive = RuleArchive(listOf(RuleArchive.App(pkg, rows)), emptyList())
        val selected = rows.mapTo(mutableSetOf()) { "$pkg/${it.rule().id()}" }
        val replace = RuleImportPlanner.plan(local, archive, selected, true)
        val merge = RuleImportPlanner.plan(local, archive, selected, false)
        for (delivery in Delivery.values()) {
            assertEquals(TransferResult.Imported(1, 1, 1, 1, 0, delivery), replace.committed(0, delivery))
            assertEquals(TransferResult.Imported(1, 1, 0, 2, 0, delivery), merge.committed(0, delivery))
        }
    }
}
