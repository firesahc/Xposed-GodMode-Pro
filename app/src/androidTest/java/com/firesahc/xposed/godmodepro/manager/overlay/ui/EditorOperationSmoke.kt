package com.firesahc.xposed.godmodepro.manager.overlay

import android.app.Activity
import android.os.Bundle
import android.view.View.MeasureSpec
import android.view.ViewGroup
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.*
import androidx.compose.ui.semantics.SemanticsProperties as Props
import androidx.compose.ui.state.ToggleableState
import com.firesahc.xposed.godmodepro.R
import com.firesahc.xposed.godmodepro.ipc.CommitReceipt
import com.firesahc.xposed.godmodepro.manager.GodModeTheme
import com.firesahc.xposed.godmodepro.manager.overlay.EditorPages.Recognition

/** Runs in the existing Instrumentation on the main thread, without a live grant or a system overlay. */
class EditorOperationSmoke private constructor(private val activity: Activity) {
    companion object {
        @JvmStatic fun verify(activity: Activity, png: String) {
            EditorFormSmoke.verify(activity, png)
            with(EditorOperationSmoke(activity)) {
                verifyFormControls()
                verifyScope()
                verifyWindowPages()
                verifyEvidenceFilters()
            }
        }
    }

    // Use a fresh first composition for each reply. Waiting for a frame on this thread would deadlock.
    private fun inspect(content: @Composable () -> Unit, assertions: Nodes.() -> Unit) {
        val parent = activity.window.decorView as ViewGroup
        val host = EditorComposeHost(activity)
        val view = host.root
        try {
            view.setContent { GodModeTheme { Column { content() } } }
            host.start()
            parent.addView(view)
            val width = (320 * activity.resources.displayMetrics.density).toInt()
            view.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            view.layout(0, 0, width, view.measuredHeight)
            val owner = (view.getChildAt(0) as RootForTest).semanticsOwner
            Nodes(owner).assertions()
        } finally {
            if (view.parent === parent) parent.removeView(view)
            host.close()
        }
    }

    private inner class Nodes(owner: SemanticsOwner) {
        private val nodes = owner.getAllSemanticsNodes(mergingEnabled = true).map { it.config }
        // Text-field decoration and test tags may belong to descendants of a merged action.
        private val children by lazy { owner.getAllSemanticsNodes(mergingEnabled = false).map { it.config } }
        private fun SemanticsConfiguration.has(text: String) =
            getOrNull(Props.Text)?.any { it.text == text } == true ||
                getOrNull(Props.ContentDescription)?.contains(text) == true
        fun has(text: String) = nodes.any { it.has(text) }
        fun has(id: Int) = has(activity.getString(id))
        fun contains(fragment: String) = children.any { n -> n.getOrNull(Props.Text)?.any { fragment in it.text } == true }
        fun node(id: Int, vararg args: Any): SemanticsConfiguration {
            val label = activity.getString(id, *args)
            return checkNotNull(nodes.firstOrNull { it.has(label) }) { "Missing $label" }
        }
        fun tag(tag: String) = children.firstOrNull { it.getOrNull(Props.TestTag) == tag }
        fun enabled(id: Int) = !node(id).contains(Props.Disabled)
        fun selected(id: Int) = node(id).getOrNull(Props.Selected) == true
        fun click(node: SemanticsConfiguration) {
            check(!node.contains(Props.Disabled) && node[SemanticsActions.OnClick].action?.invoke() == true)
        }
    }

    private fun verifyFormControls() {
        val commands = mutableListOf<String>()
        val form = EditorOperation(activity, { commands.add(it) }, { commands.add("pick") })
        val state = Bundle().apply {
            putBoolean("imageCapable", true)
            putInt("originalWidth", 320)
            putInt("originalHeight", 180)
            putFloat("originalAlpha", .75f)
        }
        form.load(null, true, state)
        inspect({ form.Content() }) {
            check(tag("applyModify") == null && tag("clearSelection") == null)
            check(!selected(R.string.remove_gone) && !selected(R.string.remove_keep))
            click(node(R.string.remove_keep))
        }
        check(commands.single() == "op:invisible")
        form.load(null, false, state)
        inspect({ form.Content() }) {
            check(tag("replacement") == null && tag("widthPx") != null && tag("heightPx") != null)
            check(contains("320") && contains("180") && contains("75"))
            click(node(R.string.op_pick))
        }
        check(commands.last() == "pick")
        form.applyModify()
        inspect({ form.Content() }) { check(has(checkNotNull(form.error))) }
        state.putBoolean("textCapable", true)
        state.putBoolean("imageCapable", false)
        form.load(null, false, state)
        inspect({ form.Content() }) {
            check(tag("pickImage") == null && tag("replacement") != null && tag("fontSize") != null)
        }
        form.load(null, false, Bundle.EMPTY)
        inspect({ form.Content() }) { check(tag("pickImage") == null && tag("replacement") == null) }
    }

    private fun verifyScope() {
        val state = Bundle().apply {
            putString("selectionMode", "UNIQUE")
            putString("feedAvailability", "ROOT_SELECTED")
        }
        val commands = mutableListOf<String>()
        fun render(enabled: Boolean, checkNodes: Nodes.() -> Unit) =
            inspect({ MatchRange(state, enabled) { commands.add(it) } }, checkNodes)
        render(true) {
            check(selected(R.string.match_unique) && !enabled(R.string.match_feed))
            check(!has(R.string.feed_operation_target) && has(R.string.range_root_selected))
        }
        state.putString("feedAvailability", "AVAILABLE")
        state.putBoolean("descendant", true)
        render(true) {
            check(enabled(R.string.match_feed) && has(R.string.range_window_unique))
            click(node(R.string.match_feed))
        }
        check(commands.single() == EditorRange.ELEMENT)
        state.apply {
            putString("selectionMode", "FEED_ROOT")
            putString("itemRootClass", "android.widget.FrameLayout")
            putInt("viewType", 0)
            putString("elementClass", "android.widget.TextView")
            putString("elementText", "广告")
            putString("containerClass", "androidx.recyclerview.widget.RecyclerView")
            putString("containerResource", "demo:id/feed")
            putInt("attachedItemCount", 5)
            putInt("eligibleItemCount", 3)
            putInt("candidateCount", 3)
            putInt("targetCount", 3)
            putBoolean("located", true)
        }
        render(true) {
            check(selected(R.string.match_feed) && selected(R.string.feed_card) && has(R.string.range_all_cards))
            check(has(activity.getString(R.string.range_sample_card, "FrameLayout", 0)))
            check(contains("广告") && contains("feed"))
            click(node(R.string.match_feed))
        }
        check(commands.size == 1) // Clicking the active mode must not change the card target.
        state.apply {
            putString("selectionMode", "FEED_ELEMENT")
            putBoolean("previewing", true)
            putString("message", "Preview in progress")
            putString("messageKind", "PREVIEW")
            putString("operation", "op:gone")
            putInt("ambiguousGroups", 1)
            putInt("targetCount", 2)
        }
        render(false) {
            check(selected(R.string.feed_element) && !enabled(R.string.feed_element) && !enabled(R.string.match_unique))
            check(!has(R.string.range_all_cards))
        }
        check(EditorFeedback.summary(activity, state) == "预览中 · 已隐藏 2 个元素 · 跳过 1 张歧义卡片")
    }

    private fun verifyWindowPages() {
        val request = java.util.UUID.randomUUID().toString()
        for (reason in CommitReceipt.Reason.values()) {
            val receipt = CommitReceipt(reason, false)
            val reply = receipt.encode(request)
            check(CommitReceipt.decode(request, reply) == receipt)
            reply.putString("error", "conflicting response")
            check(runCatching { CommitReceipt.decode(request, reply) }.exceptionOrNull() is IllegalArgumentException)
            reply.remove("error")
            reply.remove(CommitReceipt.STATUS)
            check(runCatching { CommitReceipt.decode(request, reply) }.exceptionOrNull() is IllegalArgumentException)
        }
        val state = Bundle().apply {
            putString("windowKind", "POPUP")
            putString("owner", "android.widget.PopupWindow")
            putString("host", "example.app/example.app.MainActivity")
            putInt("windowCount", 2)
            putBoolean("canClose", true)
            putBoolean("windowReady", true)
            putInt("evidenceCount", 2)
            putBoolean("canDismiss", true)
            putBoolean("evidence2", true)
            putString("evidence2Class", "android.widget.TextView")
            putString("evidence2Text", "更新应用")
            putString("evidence2TextMode", "EXACT")
            putBoolean("evidence", true)
            putString("evidenceClass", "android.widget.TextView")
            putString("evidenceResource", "example.app:id/tab")
            putString("evidenceText", "推荐")
            putString("evidenceTextMode", "CONTAINS")
            putString("evidenceParent", "android.widget.LinearLayout")
            putString("evidencePath", "[0, 2]")
            putString(CommitReceipt.STATUS, "CONFIRMED")
            putString("messageKind", "INFO")
            putString("message", "规则已保存")
        }
        val fallback = EditorFeedback.withoutReceipt(Bundle(state).apply { putString("receiptNotice", "窗口变化") })
        check(!fallback.containsKey(CommitReceipt.STATUS) && fallback.getString("message") == "窗口变化")
        check(state.containsKey(CommitReceipt.STATUS))
        val commands = mutableListOf<String>()
        fun render(mode: Recognition, checkNodes: Nodes.() -> Unit) = inspect({
            WindowRecognition(state, mode, true, {}, { commands.add(it) })
            if (mode == Recognition.EDIT) Row { WindowActions(state, true) { commands.add(it) } }
        }, checkNodes)
        render(Recognition.EDIT) {
            check(!enabled(R.string.previous_window) && enabled(R.string.next_window))
            check(has("PopupWindow") && contains("更新应用") && has("TextView · tab\n推荐"))
            check(!has(R.string.editor_window_conditions) && has(activity.getString(R.string.editor_clear_slot, 2)))
            check(enabled(R.string.whole) && enabled(R.string.enter_elements))
            click(node(R.string.rule_feature_slot, 2))
            click(node(R.string.editor_clear_slot, 2))
            click(node(R.string.next_window))
            click(node(R.string.whole))
            click(node(R.string.enter_elements))
        }
        check(commands == listOf("beginEvidence:1", "clearEvidence:1", "windowNext", "whole", "enterElements"))
        check(windowFeedback(activity, state, Recognition.EDIT).first == "规则已保存")
        render(Recognition.DETAILS) {
            check(!has("PopupWindow") && !has(R.string.previous_window))
            check(has("example.app.MainActivity") && has("example.app:id/tab"))
            check(!has(R.string.element_description) && has(R.string.mode_contains))
            check(has("android.widget.LinearLayout") && has("[0, 2]") && !has(R.string.window_marker_descendant))
        }
        state.apply {
            putString("evidenceClass", "android.widget.FrameLayout")
            putString("evidenceDescendantLabel", "TextView · 限时活动")
            putString("evidenceDescendantClass", "android.widget.TextView")
            putString("evidenceDescendantText", "限时活动")
            putString("evidenceDescendantTextMode", "EXACT")
            putString("evidenceDescendantPath", "[1]")
        }
        render(Recognition.DETAILS) {
            check(has(R.string.window_marker_descendant) && has("限时活动") && has("[1]") && has("[0, 2]"))
            check(has(R.string.editor_descendant_path))
        }
        render(Recognition.SUMMARY) {
            check(!has(R.string.change_evidence) && !has(R.string.unset_evidence))
            check(has(R.string.editor_window_conditions) && !has("[0, 2]") && !has("[1]") && contains("限时活动"))
        }
        state.putBoolean("evidence2Invalid", true)
        render(Recognition.EDIT) {
            check(!enabled(R.string.whole) && !enabled(R.string.enter_elements))
        }
        state.remove("evidence2Invalid")
        state.putInt("evidenceCount", 0)
        state.putBoolean("canDismiss", false)
        state.remove("evidence")
        state.remove("evidence2")
        commands.clear()
        render(Recognition.EDIT) {
            check(!enabled(R.string.whole) && has(R.string.rule_all_similar))
            click(node(R.string.enter_elements))
        }
        check(commands.isEmpty())
        state.putInt("evidenceCount", 1)
        state.putBoolean("evidence", true)
        state.putInt("windowCount", 1)
        state.putBoolean("evidenceInvalid", true)
        state.putBoolean("windowReady", false)
        render(Recognition.EDIT) {
            check(!has(R.string.previous_window) && enabled(R.string.editor_evidence_reselect))
            check(!enabled(R.string.whole) && !enabled(R.string.enter_elements))
        }
        val (feedback, warning) = windowFeedback(activity, state, Recognition.EDIT)
        check(warning && feedback.startsWith("规则已保存"))
        state.putString(CommitReceipt.STATUS, "REJECTED")
        state.putString("messageKind", "WARNING")
        state.putString("message", "操作被拒绝")
        check(windowFeedback(activity, state, Recognition.EDIT).first.startsWith("操作被拒绝"))
        state.putString(CommitReceipt.STATUS, "UNKNOWN")
        state.putString("message", "操作结果未确认")
        check(windowFeedback(activity, state, Recognition.EDIT).first.startsWith("操作结果未确认"))
        state.remove(CommitReceipt.STATUS)
        check(!windowFeedback(activity, state, Recognition.EDIT).first.contains("操作结果未确认"))
        state.remove("message")
        state.remove("messageKind")
        state.putBoolean("windowReady", true)
        render(Recognition.EDIT) { check(!enabled(R.string.whole) && !enabled(R.string.enter_elements)) }
        state.putBoolean("evidenceInvalid", false)
        state.putBoolean("canClose", false)
        render(Recognition.EDIT) { check(!has(R.string.whole) && enabled(R.string.enter_elements)) }
    }

    private fun verifyEvidenceFilters() {
        val state = Bundle().apply {
            putString("page", "elements")
            putBoolean("canChooseDescendant", true)
        }
        val commands = mutableListOf<String>()
        fun render(checkNodes: Nodes.() -> Unit) = inspect({
            MatchConditions(state, true, { commands.add(it) }, { commands.add(it) },
                { key, value -> commands.add("$key=$value") })
        }, checkNodes)
        render {
            check(has(R.string.no_element_rule) && enabled(R.string.set_evidence) && !has(R.string.unset_evidence))
            click(node(R.string.set_evidence))
        }
        check(commands.single() == "beginDescendant")
        state.putBoolean("descendant", true)
        state.putString("descendantLabel", "TextView · 广告")
        render { check(has("TextView · 广告") && has(activity.getString(R.string.editor_clear_slot, 2))) }
        state.apply {
            putString("page", "evidence")
            putString("evidenceRole", "WINDOW_DESCENDANT")
            putBoolean("choosingDescendant", true)
            putBoolean("path", true)
            putString("rulePath", "[1, 0]")
            putString("textMode", "PREFIX")
            putString("textValue", "推广")
        }
        render {
            check(!has(R.string.change_evidence) && !has(R.string.unset_evidence))
            check(node(R.string.editor_descendant_path)[Props.ToggleableState] == ToggleableState.On)
            check(has("[1, 0]") && has(R.string.mode_prefix))
            click(node(R.string.editor_descendant_path))
        }
        check(commands.last() == "path=false")
        state.putBoolean("choosingDescendant", false)
        state.putString("evidenceRole", "WINDOW_ELEMENT")
        render { check(has(R.string.absolute_path) && has(R.string.change_evidence) && has(activity.getString(R.string.editor_clear_slot, 2))) }
        state.putBoolean("descendant", false)
        render { check(enabled(R.string.set_evidence) && !has(R.string.unset_evidence)) }
        state.putBoolean("descendant", true)
        state.remove("evidenceRole")
        state.putString("page", "elements")
        state.putString("selectionMode", "FEED_ELEMENT")
        render { check(has(R.string.relative_path) && has(R.string.change_evidence) && has(activity.getString(R.string.editor_clear_slot, 2))) }
        state.putString("selectionMode", "FEED_ROOT")
        render { check(enabled(R.string.change_evidence) && has(activity.getString(R.string.editor_clear_slot, 2))) }
    }
}
