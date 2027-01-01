package com.firesahc.xposed.godmodepro.manager

import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.compositeOver
import com.firesahc.xposed.godmodepro.backup.RuleImportPlanner
import com.firesahc.xposed.godmodepro.rule.Rule

@Composable
internal fun rulePanelColor() = with(MaterialTheme.colors) {
    onSurface.copy(alpha = if (isLight) 0.045f else 0.07f).compositeOver(surface)
}

private fun Rule.ElementSelector.shortName() = text()?.value() ?: description()?.value()
    ?: resource()?.substringAfterLast('/') ?: viewClass()?.substringAfterLast('.')
    ?: parentClass()?.substringAfterLast('.') ?: path().joinToString("/")

internal fun ruleTitle(rule: Rule): String {
    val conditions = if (rule is Rule.ElementRule) rule.conditions() else rule.window().contains()
    val title = if (rule is Rule.WindowRule) rule.window().title()?.value() else null
    return listOfNotNull(title, conditions?.self()?.shortName(),
        conditions?.descendant()?.let { "含「${it.shortName()}」" }).joinToString(" · ")
}

// A single-rule group already shows the rule title. Retain other distinguishing window evidence.
internal fun transferWindowCaption(rule: Rule, heading: String, hint: String?): String {
    if (hint == null || rule is Rule.WindowRule && hint == "标题 · " + ruleTitle(rule)) return heading
    return "$heading · $hint"
}

internal fun ruleActionSummary(rule: Rule): String {
    if (rule !is Rule.ElementRule) return rule.operationLabel()
    val target = when {
        rule.item() == null -> "元素"
        rule.target() == Rule.Target.ITEM_ROOT -> "整个卡片"
        else -> "对应元素"
    }
    val scope = if (rule.item() == null) "" else "信息流 · "
    return scope + when (val op = rule.operation()) {
        is Rule.Remove -> "移除$target" + if (op.invisible()) " · 保留占位" else ""
        is Rule.Modify -> {
            val fields = listOfNotNull(op.width()?.let { "宽度" }, op.height()?.let { "高度" },
                op.alpha()?.let { "透明度" }, op.textSize()?.let { "字号" },
                op.text()?.let { if (it.isEmpty()) "清空文字" else "文字" }, op.image()?.let { "图片" })
            "修改$target · " + fields.joinToString("、")
        }
    }
}

internal fun Rule.WindowSelector.shortHost() =
    host().substringAfter('/').removePrefix(host().substringBefore('/') + ".")

/** Conflicts belong to applied rules, checkboxes belong to archive rows. */
internal fun overlappingImportKeys(plan: RuleImportPlanner.Plan): Set<String> {
    val overlaps = plan.batches().flatMapTo(mutableSetOf()) { batch ->
        overlappingModifications(batch.after().filter { it.enabled() }.map { it.rule() })
    }
    return plan.items().mapNotNullTo(mutableSetOf()) {
        if (it.applied() && it.appliedTarget() in overlaps) it.key() else null
    }
}

/** Static warning only. Different selectors may still resolve to the same view at runtime. */
internal fun overlappingModifications(enabled: List<Rule>): Set<Rule> {
    val first = mutableMapOf<Pair<Rule.ElementTargetSelector, Int>, Rule>()
    val overlaps = mutableSetOf<Rule>()
    for (rule in enabled) {
        if (rule !is Rule.ElementRule) continue
        val op = rule.operation() as? Rule.Modify ?: continue
        listOf(op.width(), op.height(), op.alpha(), op.textSize(), op.text(), op.image())
            .forEachIndexed { index, value ->
                if (value != null) {
                    first.putIfAbsent(rule.selector() to index, rule)?.let {
                        overlaps.add(it)
                        overlaps.add(rule)
                    }
                }
            }
    }
    return overlaps
}

private fun Rule.TextCondition.hint() = when (mode()) {
    Rule.Mode.EXACT -> value()
    Rule.Mode.CONTAINS -> "包含「${value()}」"
    Rule.Mode.PREFIX -> "前缀「${value()}」"
    Rule.Mode.SUFFIX -> "后缀「${value()}」"
}

private fun Rule.ElementSelector.hints(prefix: String) = listOfNotNull(
    text()?.let { "$prefix · ${it.hint()}" },
    description()?.let { "$prefix 描述 · ${it.hint()}" },
    resource()?.let { "$prefix · ${it.substringAfterLast('/')}" },
    path()?.let { "$prefix 路径 · ${it.joinToString("/")}" },
    parentClass()?.let { "$prefix 父容器 · ${it.substringAfterLast('.')}" },
    viewClass()?.let { "$prefix · ${it.substringAfterLast('.')}" }
)

// Pick a distinguishing line among windows sharing a heading. Never use it as the group key.
internal fun windowHints(windows: List<Rule.WindowSelector>): Map<Rule.WindowSelector, String?> {
    val result = mutableMapOf<Rule.WindowSelector, String?>()
    windows.groupBy { it.kind() to it.shortHost() }.values.forEach { peers ->
        val hints = peers.map { window ->
            buildList {
                window.title()?.let { add("标题 · ${it.hint()}") }
                window.contains()?.let { marker ->
                    addAll(marker.self().hints("特征"))
                    marker.descendant()?.let { addAll(it.hints("子元素")) }
                }
                window.detail()?.let { add("辅助文本 · ${it.hint()}") }
                window.owner()?.let { add(it) }
            }
        }
        val counts = hints.flatten().groupingBy { it }.eachCount()
        peers.forEachIndexed { index, window ->
            val lines = hints[index]
            val unique = lines.firstOrNull { counts[it] == 1 }
            result[window] = when {
                peers.size == 1 -> lines.firstOrNull()
                unique != null -> unique
                else -> listOfNotNull("条件组 ${index + 1}", lines.firstOrNull()).joinToString(" · ")
            }
        }
    }
    return result
}
