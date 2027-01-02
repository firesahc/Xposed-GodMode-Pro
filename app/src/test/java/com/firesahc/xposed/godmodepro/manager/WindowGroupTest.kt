package com.firesahc.xposed.godmodepro.manager

import com.firesahc.xposed.godmodepro.rule.Rule
import com.firesahc.xposed.godmodepro.storage.RuleManager.Entry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import java.util.UUID

class WindowGroupTest {
    private val pkg = "org.example"
    private val host = "$pkg/MainActivity"

    private fun dialog(owner: String = "one.Dialog", title: String = "更新应用") = Rule.WindowSelector(
        Rule.Kind.DIALOG, host, owner, listOf(title, "马上安装").map {
            Rule.ElementConditions(Rule.ElementSelector("TextView", null, Rule.TextCondition(Rule.Mode.EXACT, it),
                null, null, null), null)
        })

    private fun page(resource: String, child: String? = null) = Rule.WindowSelector(
        Rule.Kind.ACTIVITY, host, null, listOf(Rule.ElementConditions(
            Rule.ElementSelector("FrameLayout", resource, null, null, null, null),
            child?.let { Rule.ElementSelector("TextView", null, Rule.TextCondition(Rule.Mode.EXACT, it), null, null, null) })))

    @Test fun windowGroupsIncludeTheInternalCondition() {
        val marker = "$pkg:id/feed"
        val first = element(page(marker, "广告"))
        val second = element(page(marker, "推荐"))
        val third = element(page(marker, "广告"))
        val groups = AppRules(pkg, pkg, null, listOf(first, second, third)).windows
        assertEquals(listOf(listOf(first, third), listOf(second)), groups.map { it.entries })
    }

    private fun element(window: Rule.WindowSelector, enabled: Boolean = true) = Entry(
        Rule.ElementRule(UUID.randomUUID().toString(), pkg, window, null,
            Rule.ElementSelector("Button", "$pkg:id/action", null, null, null, null), Rule.Target.ELEMENT), enabled)

    @Test fun fullSelectorGroupsKeepAlbumOrderAndPerRuleIdentity() {
        val first = element(dialog(), enabled = false)
        val marker = element(page("$pkg:id/home"))
        val close = Entry(Rule.WindowRule(UUID.randomUUID().toString(), pkg, dialog()), true, true)
        val owner = element(dialog(owner = "two.Dialog"))
        val title = element(dialog(title = "推荐应用"))
        val otherMarker = element(page("$pkg:id/feed"))
        val album = listOf(first, marker, close, owner, title, otherMarker)
        val app = AppRules(pkg, pkg, null, album)

        assertSame(album, app.entries)
        assertEquals(listOf(first, marker, owner, title, otherMarker).map { it.rule().window() },
            app.windows.map { it.window })
        assertEquals(listOf(first, close), app.windows.first().entries)
        assertSame(close, app.windows.first().entries.last())
        assertEquals(1, app.windows.first().enabledCount)
    }

    @Test fun reloadRecomputesCountsAndDropsEmptyGroups() {
        val last = element(dialog())
        val kept = element(page("$pkg:id/home"))
        val original = AppRules(pkg, pkg, null, listOf(last, kept))
        val refreshed = original.copy(entries = listOf(Entry(kept.rule(), false)))

        assertEquals(2, original.windows.size)
        assertEquals(kept.rule().window(), refreshed.windows.single().window)
        assertEquals(0, refreshed.windows.single().enabledCount)
        assertEquals(1, original.windows.last().enabledCount)
        assertEquals(0, refreshed.copy(entries = emptyList()).windows.size)
    }
}
