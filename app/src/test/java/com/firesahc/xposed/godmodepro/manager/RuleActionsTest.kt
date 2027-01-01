package com.firesahc.xposed.godmodepro.manager

import com.firesahc.xposed.godmodepro.rule.Rule
import com.firesahc.xposed.godmodepro.storage.RuleManager.Entry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class RuleActionsTest {
    private val pkg = "org.example"
    private val actions = RuleActions()

    private fun entry(resource: String, host: String = "MainActivity", id: String = UUID.randomUUID().toString(),
                      owner: String = pkg): Entry {
        val window = Rule.WindowSelector(Rule.Kind.ACTIVITY, "$owner/$host", null, null, null, null)
        val element = Rule.ElementSelector("Button", "$owner:id/$resource", null, null, null, null)
        return Entry(Rule.ElementRule(id, owner, window, null, element, Rule.Target.ELEMENT), true, false)
    }

    private val first = entry("first")
    private val second = entry("second")
    private val other = entry("other", "DetailActivity")
    private val app = AppRules(pkg, pkg, null, listOf(first, second, other))

    @Test fun partialWindowToggleFillsThenClearsOnlyThatWindow() {
        val window = app.windows.first().entries
        actions.start()
        actions.toggle(listOf(first))
        actions.toggle(listOf(other))
        assertEquals(1, window.count { it.transferKey() in actions.selected })
        actions.toggle(window)
        assertEquals(app.entries.toSet(), actions.selected.values.toSet())
        actions.toggle(window)
        assertEquals(listOf(other), actions.selected.values.toList())
        actions.toggle(listOf(other))
        assertTrue(actions.selected.isEmpty())
        assertTrue(actions.selecting)
    }

    @Test fun selectAllAndClearKeepModeUntilFinish() {
        assertFalse(actions.selecting)
        actions.start()
        actions.toggle(listOf(second))
        actions.toggle(app.entries)
        assertEquals(app.entries.toSet(), actions.selected.values.toSet())
        actions.toggle(app.entries)
        assertTrue(actions.selected.isEmpty())
        assertTrue(actions.selecting)
        actions.toggle(app.entries)
        actions.finish()
        assertFalse(actions.selecting)
        assertTrue(actions.selected.isEmpty())
        assertTrue(actions.reconcile(emptyList()))
    }

    @Test fun reloadDropsMissingAndReplacedTargetsWithoutAdoptingNewRules() {
        actions.start()
        actions.toggle(app.entries)
        val replaced = entry("changed", id = second.rule().id())
        val refreshed = app.copy(entries = listOf(entry("new"), replaced, Entry(first.rule(), true, true)))
        assertFalse(actions.reconcile(listOf(refreshed)))
        assertSame(first, actions.selected.values.single())
        assertTrue(actions.reconcile(listOf(refreshed)))
        assertTrue(actions.selecting)
    }

    @Test fun changedEnabledStateInvalidatesSelectionAndPendingDeletionTogether() {
        actions.start()
        actions.toggle(listOf(first, second))
        actions.deletion = DeleteRequest(pkg, listOf(first, second), all = false)
        val refreshed = app.copy(entries = listOf(first, Entry(second.rule(), false), other))
        assertFalse(actions.reconcile(listOf(refreshed)))
        assertNull(actions.deletion)
        assertEquals(listOf(first), actions.selected.values.toList())
    }

    @Test fun deleteAllRequiresSameMembershipButPartialDeletionAllowsUnrelatedAdditions() {
        val request = DeleteRequest(pkg, app.entries, all = true)
        actions.deletion = request
        assertTrue(actions.reconcile(listOf(app.copy(entries = app.entries.reversed()))))
        assertSame(request, actions.deletion)
        val expanded = app.copy(entries = app.entries + entry("new"))
        assertFalse(actions.reconcile(listOf(expanded)))
        assertNull(actions.deletion)
        val partial = DeleteRequest(pkg, listOf(first), all = false)
        actions.deletion = partial
        assertTrue(actions.reconcile(listOf(expanded)))
        assertSame(partial, actions.deletion)
        assertFalse(actions.reconcile(emptyList()))
        assertNull(actions.deletion)
    }

    @Test fun deleteAllRejectsReplacementEvenWhenCountAndIdsMatch() {
        actions.deletion = DeleteRequest(pkg, app.entries, all = true)
        val replacement = entry("replacement", id = first.rule().id())
        assertFalse(actions.reconcile(listOf(app.copy(entries = listOf(replacement, second, other)))))
        assertNull(actions.deletion)
    }

    @Test fun quickActionsKeepOriginalTargetAcrossPreviewReloadAndDismissOnStateChange() {
        val quick = QuickRule(pkg, first, showToggle = true)
        actions.quick = quick
        assertTrue(actions.reconcile(listOf(app.copy(entries = listOf(Entry(first.rule(), true, true))))))
        assertSame(quick, actions.quick)
        assertFalse(actions.reconcile(listOf(app.copy(entries = listOf(Entry(first.rule(), false))))))
        assertNull(actions.quick)
    }

    @Test fun quickActionsCannotFollowAnIdIntoAnotherPackage() {
        actions.quick = QuickRule(pkg, first, showToggle = false)
        val another = "org.another"
        val sameId = entry("first", id = first.rule().id(), owner = another)
        assertFalse(actions.reconcile(listOf(AppRules(another, pkg, null, listOf(sameId)))))
        assertNull(actions.quick)
    }

    @Test fun mixedSelectionCanBeDisabledExportedAndEnabledAgainWithoutReselecting() {
        val withPreview = Entry(first.rule(), true, true)
        val alreadyOff = Entry(second.rule(), false)
        val targets = listOf(withPreview, alreadyOff)
        actions.start()
        actions.toggle(targets)

        actions.onEnabledChanged(targets, false)
        val disabled = listOf(Entry(first.rule(), false, true), alreadyOff)
        val refreshed = app.copy(entries = disabled + other)
        assertTrue(actions.reconcile(listOf(refreshed)))
        assertEquals(disabled.toSet(), actions.selected.values.toSet())
        assertEquals(disabled, actions.exportSelection(refreshed))
        assertTrue(actions.selecting)

        actions.onEnabledChanged(actions.selected.values.toList(), true)
        val enabled = listOf(withPreview, second)
        assertTrue(actions.reconcile(listOf(app.copy(entries = enabled + other))))
        assertEquals(enabled.toSet(), actions.selected.values.toSet())
        assertTrue(actions.selecting)
    }

    @Test fun successfulChangeDoesNotAcceptExternalEditsOnReload() {
        actions.start()
        actions.toggle(app.entries)
        actions.onEnabledChanged(app.entries, false)
        val disabled = Entry(first.rule(), false)
        val replaced = Entry(entry("changed", id = second.rule().id()).rule(), false)
        val refreshed = app.copy(entries = listOf(disabled, replaced, other))
        assertFalse(actions.reconcile(listOf(refreshed)))
        assertEquals(listOf(disabled), actions.selected.values.toList())
        assertTrue(actions.selecting)
    }

    @Test fun deletionRemovesOnlyCommittedTargetsAndAllowsAnotherSelectionAtZero() {
        actions.start()
        actions.toggle(listOf(first, second))
        actions.onDeleted(listOf(first))
        assertTrue(actions.reconcile(listOf(app.copy(entries = listOf(second, other)))))
        assertEquals(listOf(second), actions.selected.values.toList())
        actions.onDeleted(listOf(second))
        assertTrue(actions.reconcile(listOf(app.copy(entries = listOf(other)))))
        assertTrue(actions.selected.isEmpty())
        assertTrue(actions.selecting)
        actions.toggle(listOf(other))
        assertEquals(listOf(other), actions.selected.values.toList())
    }

    @Test fun exportUsesCurrentPreviewPresenceAndAppOrderWithoutChangingSelection() {
        val oldSecond = Entry(second.rule(), true, true)
        actions.start()
        actions.toggle(listOf(oldSecond, first))
        val newFirst = Entry(first.rule(), true, true)
        val refreshed = app.copy(entries = listOf(newFirst, other, second))
        assertEquals(listOf(newFirst, second), actions.exportSelection(refreshed))
        assertEquals(setOf(first, oldSecond), actions.selected.values.toSet())
        assertTrue(actions.selecting)
    }

    @Test fun exportRejectsEntireSelectionIfAnyTargetIsMissingReplacedOrToggled() {
        actions.start()
        actions.toggle(listOf(first, second))
        val replaced = entry("changed", id = second.rule().id())
        val toggled = Entry(second.rule(), false)
        assertNull(actions.exportSelection(app.copy(entries = listOf(first, other))))
        assertNull(actions.exportSelection(app.copy(entries = listOf(first, replaced, other))))
        assertNull(actions.exportSelection(app.copy(entries = listOf(first, toggled, other))))
    }
}
