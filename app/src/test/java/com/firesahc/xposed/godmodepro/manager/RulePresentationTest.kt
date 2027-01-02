package com.firesahc.xposed.godmodepro.manager

import com.firesahc.xposed.godmodepro.rule.Rule
import com.firesahc.xposed.godmodepro.backup.RuleArchive
import com.firesahc.xposed.godmodepro.backup.RuleImportPlanner
import com.firesahc.xposed.godmodepro.storage.RuleManager
import org.junit.Assert.assertEquals
import com.firesahc.xposed.godmodepro.R
import org.junit.Test
import java.util.UUID

class RulePresentationTest {
    private val pkg = "example.app"
    private val host = "$pkg/$pkg.ui.Home"
    private val id = UUID.randomUUID().toString()
    private val anchor = Rule.ElementSelector("android.widget.FrameLayout", null, null, null, null, null)
    private fun marker(value: String, path: List<Int>? = null) = Rule.ElementConditions(anchor,
        Rule.ElementSelector("TextView", null, Rule.TextCondition(Rule.Mode.EXACT, value), null, path, null))
    private fun page(conditions: Rule.ElementConditions? = null) =
        Rule.WindowSelector(Rule.Kind.ACTIVITY, host, null, listOfNotNull(conditions))
    private fun dialog(mode: Rule.Mode, owner: String, value: String = "更新应用") = Rule.WindowSelector(
        Rule.Kind.DIALOG, host, owner, listOf(
            Rule.ElementConditions(Rule.ElementSelector("TextView", null, Rule.TextCondition(mode, value),
                null, null, null), null),
            Rule.ElementConditions(Rule.ElementSelector("Button", null, Rule.TextCondition(Rule.Mode.EXACT, "安装"),
                null, null, null), null)))

    @Test fun distinguishChildrenAndPathsSharingTheSameHost() {
        val pages = listOf(page(marker("广告")), page(marker("推荐")))
        assertEquals("ui.Home", pages.first().shortHost())
        val hints = windowHints(pages).values.filterNotNull()
        assertEquals(listOf("广告", "推荐"), hints.map { it.value })
        assertEquals(true, hints.all { it.child && it.field == HintField.TEXT })
        val paths = listOf(page(marker("广告", listOf(0))), page(marker("广告", listOf(1))))
        assertEquals(listOf("0", "1"), windowHints(paths).values.map { it?.value })
        assertEquals(null, windowHints(listOf(page()))[page()])
    }

    @Test fun distinguishFeatureModesAndOwnersWithoutComparingTranslatedText() {
        val dialog = dialog(Rule.Mode.EXACT, "one.Dialog")
        val other = dialog(Rule.Mode.PREFIX, "one.Dialog")
        assertEquals(2, windowHints(listOf(dialog, other)).values.toSet().size)
        val collision = listOf(dialog(Rule.Mode.EXACT, "one.Dialog", "包含「A」"),
            dialog(Rule.Mode.CONTAINS, "one.Dialog", "A"))
        assertEquals(setOf(Rule.Mode.EXACT, Rule.Mode.CONTAINS), windowHints(collision).values.map { it?.mode }.toSet())
        val owners = listOf(dialog, dialog(Rule.Mode.EXACT, "two.Dialog"))
        assertEquals(listOf("one.Dialog", "two.Dialog"), windowHints(owners).values.map { it?.value })
        val close = Rule.WindowRule(id, pkg, dialog)
        assertEquals(setOf("安装", "更新应用"), ruleNames(close).map { it.first }.toSet())
        assertEquals(true, windowHints(listOf(dialog)).getValue(dialog)?.repeatsName(close))
        assertEquals(false, windowHints(owners).getValue(dialog)?.repeatsName(close))
    }

    @Test fun actionFollowsTargetButNameFollowsAnchor() {
        fun feed(target: Rule.Target) = Rule.ElementRule(id, pkg, Rule.ElementTargetSelector(
            page(), Rule.ItemScope(anchor, null, null), marker("广告"), target), Rule.Remove(true))
        val card = feed(Rule.Target.ITEM_ROOT)
        val element = feed(Rule.Target.ELEMENT)
        assertEquals(listOf("FrameLayout" to "广告"), ruleNames(card))
        assertEquals(ruleNames(card), ruleNames(element))
        assertEquals(listOf(R.string.rule_width, R.string.op_alpha, R.string.op_clear),
            modificationFields(Rule.Modify(0, null, 0f, null, "", null)))
    }

    @Test fun ordinaryElementUsesDescriptionBeforeResourceAndSkipsWindowMarker() {
        val selector = Rule.ElementSelector("Button", "$pkg:id/action", null,
            Rule.TextCondition(Rule.Mode.EXACT, "立即查看"), null, null)
        val rule = Rule.ElementRule(id, pkg, page(marker("广告")), null, selector, Rule.Target.ELEMENT)
        assertEquals("立即查看", ruleNames(rule).single().first)
    }

    @Test fun overwriteWarnsOnArchiveKeyWhenKeepingLocalIdentity() {
        fun rule(width: Int) = Rule.ElementRule(UUID.randomUUID().toString(), pkg, page(), null,
            anchor, Rule.Target.ELEMENT).withOperation(Rule.Modify(width, null, null, null, null, null))
        val original = rule(100)
        val other = rule(200)
        val incoming = rule(100)
        val keys = setOf("$pkg/${incoming.id()}")
        fun plan(enable: Boolean, replace: Boolean) = RuleImportPlanner.plan(
            listOf(RuleManager.Entry(original, !enable, false), RuleManager.Entry(other, true, false)),
            RuleArchive(listOf(RuleArchive.App(pkg, listOf(RuleArchive.Row(incoming, enable, null)))), emptyList()),
            keys, replace)
        val overwrite = plan(true, true)
        assertEquals(emptyList<String>(), overwrite.errors())
        assertEquals(original, overwrite.items().single().appliedTarget())
        assertEquals(keys, overlappingImportKeys(overwrite))
        assertEquals(emptySet<String>(), overlappingImportKeys(plan(false, true)))
        assertEquals(emptySet<String>(), overlappingImportKeys(plan(false, false)))
        assertEquals(emptySet<String>(), overlappingImportKeys(plan(true, false)))
    }

    @Test fun overlapRequiresSameSelectorAndSharedModifiedField() {
        fun change(width: Int?, text: String?, condition: Rule.ElementConditions? = null) =
            Rule.ElementRule(UUID.randomUUID().toString(), pkg, page(condition), null, anchor, Rule.Target.ELEMENT)
                .withOperation(Rule.Modify(width, null, null, null, text, null))
        val size = change(0, null)
        val clear = change(null, "")
        val otherPage = change(0, "", marker("其他"))
        val both = change(120, "替换")
        assertEquals(emptySet<Rule>(), overlappingModifications(listOf(size, clear, otherPage)))
        assertEquals(setOf(size, clear, both), overlappingModifications(listOf(both, size, clear, otherPage)))
    }
}
