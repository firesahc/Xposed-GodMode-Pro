package com.firesahc.xposed.godmodepro.manager

import com.firesahc.xposed.godmodepro.rule.Rule
import com.firesahc.xposed.godmodepro.backup.RuleArchive
import com.firesahc.xposed.godmodepro.backup.RuleImportPlanner
import com.firesahc.xposed.godmodepro.storage.RuleManager
import org.junit.Assert.assertEquals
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
        Rule.WindowSelector(Rule.Kind.ACTIVITY, host, null, null, null, conditions)
    private fun dialog(mode: Rule.Mode, owner: String) = Rule.WindowSelector(Rule.Kind.DIALOG, host,
        owner, Rule.TextCondition(mode, "更新应用"), null, null)

    @Test fun distinguishChildrenAndPathsSharingTheSameHost() {
        val pages = listOf(page(marker("广告")), page(marker("推荐")))
        assertEquals("ui.Home", pages.first().shortHost())
        assertEquals(listOf("子元素 · 广告", "子元素 · 推荐"), windowHints(pages).values.toList())
        val paths = listOf(page(marker("广告", listOf(0))), page(marker("广告", listOf(1))))
        assertEquals(listOf("子元素 路径 · 0", "子元素 路径 · 1"), windowHints(paths).values.toList())
        assertEquals(null, windowHints(listOf(page()))[page()])
    }

    @Test fun distinguishTitleModesAndOwners() {
        val dialog = dialog(Rule.Mode.EXACT, "one.Dialog")
        val other = dialog(Rule.Mode.PREFIX, "one.Dialog")
        assertEquals(2, windowHints(listOf(dialog, other)).values.toSet().size)
        val owners = listOf(dialog, dialog(Rule.Mode.EXACT, "two.Dialog"))
        assertEquals(listOf("one.Dialog", "two.Dialog"), windowHints(owners).values.toList())
        val close = Rule.WindowRule(id, pkg, dialog)
        assertEquals("更新应用", ruleTitle(close))
        assertEquals("关闭窗口", ruleActionSummary(close))
    }

    @Test fun transferCaptionOnlyOmitsRepeatedWindowTitles() {
        val window = dialog(Rule.Mode.EXACT, "one.Dialog")
        val close = Rule.WindowRule(id, pkg, window)
        val heading = "对话框 · ui.Home"
        assertEquals(heading, transferWindowCaption(close, heading, windowHints(listOf(window))[window]))
        assertEquals("$heading · one.Dialog", transferWindowCaption(close, heading, "one.Dialog"))
        val element = Rule.ElementRule(id, pkg, Rule.ElementTargetSelector(
            window, null, marker("广告"), Rule.Target.ELEMENT), Rule.Remove(false))
        assertEquals("$heading · 标题 · 更新应用", transferWindowCaption(element, heading, "标题 · 更新应用"))
    }

    @Test fun actionFollowsTargetButNameFollowsAnchor() {
        fun feed(target: Rule.Target) = Rule.ElementRule(id, pkg, Rule.ElementTargetSelector(
            page(), Rule.ItemScope(anchor, null, null), marker("广告"), target), Rule.Remove(true))
        val card = feed(Rule.Target.ITEM_ROOT)
        val element = feed(Rule.Target.ELEMENT)
        assertEquals("FrameLayout · 含「广告」", ruleTitle(card))
        assertEquals(ruleTitle(card), ruleTitle(element))
        assertEquals("信息流 · 移除整个卡片 · 保留占位", ruleActionSummary(card))
        assertEquals("信息流 · 移除对应元素 · 保留占位", ruleActionSummary(element))
        assertEquals("信息流 · 修改整个卡片 · 宽度、透明度、清空文字",
            ruleActionSummary(card.withOperation(Rule.Modify(0, null, 0f, null, "", null))))
    }

    @Test fun ordinaryElementUsesDescriptionBeforeResourceAndSkipsWindowMarker() {
        val selector = Rule.ElementSelector("Button", "$pkg:id/action", null,
            Rule.TextCondition(Rule.Mode.EXACT, "立即查看"), null, null)
        val rule = Rule.ElementRule(id, pkg, page(marker("广告")), null, selector, Rule.Target.ELEMENT)
        assertEquals("立即查看", ruleTitle(rule))
        assertEquals("移除元素", ruleActionSummary(rule))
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
