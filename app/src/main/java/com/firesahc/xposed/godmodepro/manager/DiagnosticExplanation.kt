package com.firesahc.xposed.godmodepro.manager

import org.json.JSONObject

internal data class DiagnosticExplanation(val summary: String, val action: String)

internal fun explainDiagnostic(row: JSONObject): DiagnosticExplanation? {
    val reason = row.optString("reason")
    val code = reason.ifEmpty { row.optString("outcome") }.ifEmpty { row.optString("errorCode") }
    if (row.optString("event") == "pipeline.drop") return when (code) {
        "UNKNOWN_GENERATION" -> DiagnosticExplanation("日志策略尚未就绪", "等待系统与管理端完成握手；此阶段仅统计次数。")
        "EXPIRED" -> DiagnosticExplanation("缓存记录已过期", "检查管理端是否长时间不可连接。")
        "FULL", "EVICTED", "BUSY" -> DiagnosticExplanation("日志队列繁忙", "缩小详细诊断范围，检查积压和限流情况。")
        "TOO_LARGE", "INVALID" -> DiagnosticExplanation("日志记录未通过校验", "核对各进程加载的模块版本。")
        "STALE", "DISABLED" -> DiagnosticExplanation("日志策略或实例已变化", "刷新策略并重新触发需要诊断的操作。")
        "CHECKPOINT_FAILED" -> DiagnosticExplanation("未确认日志同步完成", "检查存储空间和最近同步时间。")
        "CHECKPOINT_TIMEOUT" -> DiagnosticExplanation("日志同步回执超时", "这是此前的等待结果。请核对最近同步时间，日志可能已在稍后写入。")
        "CHECKPOINT_REJECTED" -> DiagnosticExplanation("管理端未确认本轮同步", "检查排空状态、丢弃计数和写入错误。")
        "CHECKPOINT_UNAVAILABLE" -> DiagnosticExplanation("日志同步通道不可用", "检查管理端连接和日志能力。")
        "CHECKPOINT_STALE" -> DiagnosticExplanation("旧日志策略的同步请求已作废", "查看策略更新后的同步状态。")
        else -> DiagnosticExplanation("日志交付未确认", "结合相邻记录核实操作结果，不能据此判定业务失败。")
    }
    return when (code) {
        "WINDOW_SELECTOR", "ELEMENT_SELECTOR" -> {
            val target = if (code == "WINDOW_SELECTOR") "窗口" else "元素"
            when (row.optString("status")) {
                "MATCHED" -> DiagnosticExplanation("${target}已匹配", "查看后续效果记录，确认规则是否生效。")
                "NOT_MATCHED" -> DiagnosticExplanation("${target}未匹配", "检查规则中的${target}条件是否符合当前页面。")
                "AMBIGUOUS" -> DiagnosticExplanation("${target}有多个候选", "增加筛选条件，缩小匹配范围。")
                "INCOMPLETE" -> DiagnosticExplanation("${target}信息不完整", "等待页面加载完成后再试。")
                else -> DiagnosticExplanation("${target}匹配结果未知", "重新打开页面并查看最新匹配记录。")
            }
        }
        "TREE_INCOMPLETE" -> DiagnosticExplanation("界面结构不完整", "等待页面加载完成后重试。")
        "TITLE_PENDING" -> DiagnosticExplanation("窗口标题尚未就绪", "等标题出现后再次检查匹配结果。")
        "KIND_UNKNOWN" -> DiagnosticExplanation("无法识别窗口类型", "在目标窗口重新选取规则。")
        "INSPECTION_FAILED" -> DiagnosticExplanation("无法读取窗口信息", "重新打开窗口，检查目标应用版本。")
        "CLOSE_FAILED" -> DiagnosticExplanation("关闭窗口失败", "手动关闭窗口并检查关闭规则。")
        "EVALUATION_FAILED" -> DiagnosticExplanation("规则评估失败", "逐条停用相关规则并复测。")
        "INVALID_SNAPSHOT" -> DiagnosticExplanation("规则快照无效", "刷新规则后重新打开目标应用。")
        "PATH_MISSING", "STRUCTURE_CHANGED" -> DiagnosticExplanation("元素路径或页面结构已变化", "重新选取目标元素。")
        "BINDER_UNAVAILABLE", "AUTHORITY_UNAVAILABLE", "TARGET_UNAVAILABLE", "STORAGE_NOT_READY" ->
            DiagnosticExplanation("服务暂时不可用", "检查模块启用状态，等待重新连接。")
        "OWNER_LOST", "HOST_RESTORED", "HOST_WRITE" -> DiagnosticExplanation("目标应用已接管显示状态", "检查页面刷新后元素是否重新出现。")
        "APPLY_FAILED" -> DiagnosticExplanation("应用效果失败", "检查目标元素是否仍在当前页面。")
        "RESTORE_FAILED" -> DiagnosticExplanation("恢复显示失败", "重新进入页面并确认元素状态。")
        else -> when {
            reason.isNotEmpty() -> DiagnosticExplanation("未识别的诊断原因", "结合下方原因码和同一来源的相邻记录排查。")
            row.optString("event") == "manager.uncaught" -> DiagnosticExplanation("管理应用发生未捕获异常", "记录复现步骤并导出对应时段的诊断包。")
            row.optString("event") == "commit.unconfirmed" -> DiagnosticExplanation("提交结果尚未确认", "先刷新规则列表，核实变更后再决定是否重试。")
            else -> null
        }
    }
}
