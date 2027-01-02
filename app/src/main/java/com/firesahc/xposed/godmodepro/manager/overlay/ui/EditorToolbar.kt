package com.firesahc.xposed.godmodepro.manager.overlay

import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.res.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.firesahc.xposed.godmodepro.R
import com.firesahc.xposed.godmodepro.ipc.CommitReceipt
import com.firesahc.xposed.godmodepro.ipc.EditorCommand
import com.firesahc.xposed.godmodepro.manager.GodModeTheme
import com.firesahc.xposed.godmodepro.manager.overlay.EditorPages.Panel
import com.firesahc.xposed.godmodepro.manager.overlay.EditorPages.Recognition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Each accepted reply is read-only. Browsing never replaces the confirmed selection. */
private data class Screen(
    val id: String?, val reply: Bundle?, val panel: Panel, val editing: String?,
    val folded: Boolean, val busy: Boolean, val picking: Boolean, val recoverable: Boolean,
    val options: List<String>?, val hint: Int
) {
    val page = reply?.getString("page")
    val main = panel == Panel.MAIN
    val windows = page == "windows"
    val evidence = page == "evidence"
    val elements = page == "elements"
    val details = panel == Panel.DETAILS || panel == Panel.WINDOW_DETAILS
    val preview = reply?.getBoolean("previewing") == true
    val recovering = reply?.getBoolean("recovering") == true
    val browsing = reply?.getBoolean("browsing") == true
    val hasWindow = (reply?.getInt("windowCount") ?: 0) > 0
    val recognition = if (panel == Panel.WINDOW_DETAILS && hasWindow) Recognition.DETAILS
        else EditorPages.recognition(page, hasWindow)
    val navigate = main && (elements || evidence) && editing == null && !folded && !busy && !preview && !recovering && !browsing
    val invalid = evidence && reply?.getBoolean("editable") == true && !reply.getBoolean("canConfirmEvidence")
    val invalidHint = if (reply?.getBoolean("canChooseDescendant") == true && !reply.getBoolean("descendant"))
        R.string.editor_evidence_container_hint else R.string.editor_invalid_evidence_conditions
}

internal class EditorToolbar(private val context: Context, private val window: EditorWindow) {
    private val host = EditorComposeHost(context)
    val root: View get() = host.root
    val navigator = ElementNavigator(window::command)
    val operation = EditorOperation(context, window::submit, window::pickImage)
    val input = EditorInput(window::cancelInput, window::apply)
    private var current by mutableStateOf<Screen?>(null)
    private var browsingSummary by mutableStateOf<Pair<String,String>?>(null)
    private var failed by mutableStateOf(false)
    private var scroll by mutableStateOf(ScrollState(0))

    init {
        host.root.setContent {
            GodModeTheme {
                current?.let { Toolbar(it) }
            }
        }
    }

    fun start() = host.start()
    fun close() = host.close()
    fun savedScroll() = scroll.value
    fun restoreScroll(y: Int) { scroll = ScrollState(y) }
    fun error() { failed = true }
    fun browse(reply: Bundle) { browsingSummary = elementSummary(context, reply) }

    fun showsReceipt(reply: Bundle, panel: Panel, editing: String?, folded: Boolean, picking: Boolean): Boolean {
        if (!EditorFeedback.hasReceipt(reply.getString(CommitReceipt.STATUS)) ||
            reply.getString("message").isNullOrEmpty() || folded || picking || editing != null) return false
        // render() has already handled live browsing. present() clears failed and browsingSummary.
        return !reply.getBoolean("recovering") &&
            EditorPages.feedbackVisible(reply.getString("page"), panel, EditorFeedback.warning(reply))
    }

    fun present(id: String?, reply: Bundle?, panel: Panel, editing: String?, folded: Boolean,
                busy: Boolean, picking: Boolean, recoverable: Boolean, options: List<String>?, hint: Int) {
        val screen = Screen(id, reply, panel, editing, folded, busy, picking, recoverable, options, hint)
        // finish marks the window busy before its reply. Keep the final gesture position meanwhile.
        if (!busy) {
            if (reply != null) navigator.render(reply, screen.navigate)
            browsingSummary = null
        }
        failed = false
        current = screen
    }

    @Composable
    private fun Toolbar(s: Screen) {
        val locked = s.busy || s.browsing || browsingSummary != null
        Surface(shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, colorResource(R.color.tool_outline))) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp)) {
                Header(s, locked)
                if (!s.folded && !s.picking) {
                    ToolDivider()
                    Column(Modifier.weight(1f, fill = false).heightIn(max = 288.dp).verticalScroll(scroll)) {
                        when {
                            s.reply == null -> s.options?.forEach { id ->
                                key(id) { Target(id, !locked) }
                            }
                            s.editing == "operation" -> operation.Content()
                            s.editing != null -> input.Content()
                            else -> Body(s, s.reply, locked)
                        }
                    }
                    if (s.reply == null) {
                        Message(context.getString(s.hint), false, false)
                        ToolDivider()
                        val manual = s.options != null
                        ToolButton(stringResource(if (manual) R.string.auto_follow else R.string.manual_target),
                            Modifier.fillMaxWidth(), !locked, primary = true) {
                            if (manual) window.choose(null) else window.switchTarget()
                        }
                    } else if (s.editing == null) {
                        if (scroll.maxValue in 1 until Int.MAX_VALUE) ToolDivider()
                        Feedback(s, s.reply)
                        if (!s.details && (!s.windows || s.hasWindow || s.reply.getBoolean("canUndo"))) {
                            ToolDivider()
                            Footer(s, s.reply, !locked)
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                }
            }
        }
    }

    @Composable
    private fun app(id: String): Pair<String, androidx.compose.ui.graphics.ImageBitmap?> {
        val name = id.substringBeforeLast(':')
        return key(id) {
            produceState<Pair<String, androidx.compose.ui.graphics.ImageBitmap?>>(name to null, id) {
                value = withContext(Dispatchers.IO) {
                    val pm = context.packageManager
                    try {
                        val info = pm.getApplicationInfo(name, 0)
                        val label = info.loadLabel(pm).toString().trim().ifEmpty { name }
                        label to info.loadIcon(pm).toBitmap(96, 96).asImageBitmap()
                    } catch (_: PackageManager.NameNotFoundException) {
                        name to null
                    } catch (_: RuntimeException) {
                        name to null
                    }
                }
            }.value
        }
    }

    @Composable
    private fun Target(id: String, enabled: Boolean) {
        val (name, icon) = app(id)
        val pkg = id.substringBeforeLast(':')
        Row(Modifier.fillMaxWidth().clickable(enabled) { window.choose(id) }
            .heightIn(min = 48.dp).padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) Image(icon, null, Modifier.size(30.dp))
            Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
                Text(name, fontSize = 14.sp)
                if (name != pkg) Text(pkg, fontSize = 12.sp, color = colorResource(R.color.tool_secondary))
            }
            if (':' in id) Text(stringResource(R.string.editor_process_id, id.substringAfterLast(':')), fontSize = 12.sp)
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    private fun Header(s: Screen, locked: Boolean) {
        val choose = s.windows && s.main && !s.folded
        val title = when {
            s.id == null -> if (s.options != null) R.string.choose_target else R.string.waiting_target
            s.folded -> 0
            s.editing == "operation" -> if (operation.removing()) R.string.remove_element else R.string.modify_element
            s.editing != null -> if (s.editing == "text") R.string.editor_text_match else R.string.editor_description_match
            s.panel == Panel.CONDITIONS -> R.string.conditions
            s.panel == Panel.RANGE -> R.string.target_range
            s.panel == Panel.DETAILS -> R.string.editor_details
            s.panel == Panel.WINDOW_DETAILS -> R.string.editor_window_details
            s.evidence -> if (s.reply?.getBoolean("choosingDescendant") == true) R.string.editor_descendant else R.string.editor_pick
            s.page == "whole" -> R.string.whole
            else -> 0
        }
        val application = s.id?.let { app(it) }
        val label = when (title) {
            0 -> application?.first.orEmpty()
            R.string.editor_pick -> stringResource(title, (s.reply?.getInt("evidenceSlot") ?: 0) + 1)
            else -> stringResource(title)
        }
        val description = stringResource(R.string.condition_label, label,
            stringResource(if (choose) R.string.editor_switch_hint else R.string.editor_handle))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (s.id != null && !choose && !s.folded)
                Action(R.drawable.ic_tool_back, R.string.back, !locked, window::back)
            Row(Modifier.weight(1f).heightIn(min = 48.dp).pointerInteropFilter { window.drag(it) }
                .semantics(mergeDescendants = true) {
                    contentDescription = description
                    if (choose && !locked) onClick { window.chooseApplication(); true }
                }.padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (title == 0 && !s.folded) application?.second?.let {
                    Image(it, null, Modifier.size(24.dp))
                    Spacer(Modifier.width(8.dp))
                }
                Text(label, Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.Medium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (choose) Icon(painterResource(R.drawable.ic_tool_down), null)
            }
            Action(if (s.folded) R.drawable.ic_tool_expand else R.drawable.ic_tool_collapse,
                if (s.folded) R.string.expand else R.string.collapse, true) { window.fold(!s.folded) }
            Action(R.drawable.ic_tool_close, R.string.exit, true, window::exit)
        }
    }

    @Composable
    private fun Action(icon: Int, label: Int, enabled: Boolean, click: () -> Unit) {
        IconButton(click, Modifier.size(48.dp), enabled) {
            Icon(painterResource(icon), stringResource(label))
        }
    }

    @Composable
    private fun Body(s: Screen, state: Bundle, locked: Boolean) {
        val enabled = !locked && !s.preview && !s.recovering && state.getBoolean("editable")
        when {
            s.recognition != Recognition.HIDDEN ->
                WindowRecognition(state, s.recognition, !locked, { window.open(Panel.WINDOW_DETAILS) }, window::command)
            s.panel == Panel.CONDITIONS ->
                MatchConditions(state, enabled, window::candidate, window::openInput, window::toggle)
            s.panel == Panel.RANGE -> MatchRange(state, enabled, window::chooseRange)
            s.panel == Panel.DETAILS -> ElementDetails(state)
            s.main && (s.elements || s.evidence) -> {
                Navigator(s, state, locked)
                if (s.evidence) {
                    val hint = when {
                        s.invalid -> s.invalidHint
                        state.getBoolean("choosingDescendant") -> R.string.choose_descendant
                        else -> R.string.choose_evidence
                    }
                    Message(state.getString("message").orEmpty().ifEmpty { context.getString(hint) },
                        EditorFeedback.warning(state), false)
                }
                Row {
                    Entry(R.string.conditions, enabled) { window.open(Panel.CONDITIONS) }
                    if (s.elements) {
                        val feed = EditorRange.feed(state.getString("selectionMode"))
                        Entry(if (feed) R.string.match_feed else R.string.match_unique, enabled) { window.open(Panel.RANGE) }
                    }
                }
                if (s.elements) {
                    val op = state.getString("operation").orEmpty()
                    val allowed = enabled && state.containsKey("located")
                    Row(Modifier.padding(vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Entry(R.string.remove, allowed, op == "op:gone" || op == "op:invisible") { window.openOperation(true) }
                        Entry(R.string.modify, allowed, op.startsWith("op:modify:")) { window.openOperation(false) }
                    }
                    if (s.recoverable && state.getBoolean("imageCapable"))
                        ToolButton(stringResource(R.string.op_resume_input), Modifier.fillMaxWidth(), enabled,
                            onClick = window::resumeInput)
                }
            }
        }
    }

    @Composable
    private fun Navigator(s: Screen, state: Bundle, locked: Boolean) {
        val inspect = s.elements && !locked && state.getInt("position", -1) >= 0
        val (label, value) = browsingSummary ?: elementSummary(context, state)
        val total = state.getInt("total")
        val index = if (total > 0) navigator.position + 1 else 0
        Row(Modifier.fillMaxWidth().then(if (inspect) Modifier.clickable { window.open(Panel.DETAILS) } else Modifier)
            .heightIn(min = 48.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 6.dp)) {
                Text(label, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(value, color = colorResource(R.color.tool_secondary), fontSize = 13.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(stringResource(R.string.element_index, index, total), fontSize = 13.sp, color = MaterialTheme.colors.primary)
            if (inspect) Icon(painterResource(R.drawable.ic_tool_next), null, Modifier.size(20.dp))
        }
        navigator.Content(state, s.navigate)
        ToolDivider()
    }

    @Composable
    private fun Feedback(s: Screen, state: Bundle) {
        val (message, warning) = when {
            failed -> context.getString(R.string.op_error) to true
            s.recovering -> context.getString(if (state.containsKey("recoveryTicket"))
                R.string.editor_range_offer else R.string.editor_range_wait) to true
            s.recognition != Recognition.HIDDEN -> windowFeedback(context, state, s.recognition)
            else -> EditorFeedback.summary(context, state).ifEmpty {
                if (s.panel == Panel.CONDITIONS && s.invalid) context.getString(s.invalidHint) else ""
            } to EditorFeedback.warning(state)
        }
        if (!EditorPages.feedbackVisible(s.page, s.panel, warning)) return
        // A shorter browsing hint must not move the slider out from under the pointer.
        val browsing = browsingSummary != null && s.elements
        Box {
            val text = if (state.getBoolean("rangePreviewing"))
                message + "\n" + stringResource(R.string.editor_range_active) else message
            if (text.isNotEmpty()) Message(text, warning, s.preview,
                if (browsing) Modifier.alpha(0f).clearAndSetSemantics { } else Modifier)
            if (browsing) Message(stringResource(R.string.editor_browsing), false, false)
        }
    }

    @Composable
    private fun Footer(s: Screen, state: Bundle, enabled: Boolean) {
        val canSave = state.getBoolean("canSave")
        val canPreview = state.getBoolean("canPreview")
        val currentProtocol = !s.elements || state.containsKey("located")
        val first = !s.preview && state.getBoolean("needsPreview") && canPreview
        Row(Modifier.fillMaxWidth()) {
            if (!s.main) {
                ToolButton(stringResource(R.string.editor_done), Modifier.weight(1f), enabled, true) { window.open(Panel.MAIN) }
                return@Row
            }
            if (s.recovering) {
                ToolButton(stringResource(R.string.editor_cancel_preview), Modifier.weight(1f), enabled) {
                    window.command("cancelPreview")
                }
                state.getString("recoveryTicket")?.let { ticket ->
                    val action = EditorCommand.selected("previewRange", state.getString("selectionId"),
                        state.getString("selectionMode"), ticket)
                    ToolButton(stringResource(R.string.editor_preview_range), Modifier.weight(1.4f), enabled, true) {
                        window.command(action)
                    }
                }
                return@Row
            }
            if (s.windows && s.hasWindow) key(s.id) { WindowActions(state, enabled, window::command) }
            if (s.evidence) {
                ToolButton(stringResource(R.string.cancel), Modifier.weight(1f), enabled) { window.candidate("cancelEvidence") }
                ToolButton(stringResource(R.string.confirm_evidence), Modifier.weight(1f),
                    enabled && state.getBoolean("canConfirmEvidence"), true) { window.candidate("confirmEvidence") }
            }
            if (s.elements) ToolButton(stringResource(if (s.preview) R.string.editor_cancel_preview else R.string.preview),
                Modifier.weight(1f), enabled && (s.preview || currentProtocol && canPreview), first) {
                    window.command(if (s.preview) "cancelPreview" else "preview")
                }
            if (s.elements || s.windows && state.getBoolean("canUndo"))
                ToolButton(stringResource(R.string.undo), Modifier.weight(1f), enabled && state.getBoolean("canUndo")) {
                    window.command("undo")
                }
            if (s.elements || s.page == "whole")
                ToolButton(stringResource(if (s.elements) R.string.block_element else R.string.save_window),
                    Modifier.weight(1.2f), enabled && currentProtocol && canSave, !first && (canSave || !s.elements)) {
                    window.command("save")
                }
        }
    }
}

@Composable
internal fun RowScope.WindowActions(state: Bundle, enabled: Boolean, command: (String) -> Unit) {
    val ready = enabled && Recognition.EDIT.canEnter(state.getBoolean("windowReady"), state.invalidWindowFeature())
    val close = state.getBoolean("canClose")
    val broad = state.getString("windowKind") != "ACTIVITY" && state.getInt("evidenceCount") == 0
    var confirming by remember(state.getLong("windowId"), state.getLong("version"), broad, ready) { mutableStateOf(false) }
    if (confirming) {
        ToolButton(stringResource(R.string.cancel), Modifier.weight(1f), ready) { confirming = false }
        ToolButton(stringResource(R.string.editor_confirm_broad), Modifier.weight(2f), ready, true) {
            confirming = false
            command("enterElements")
        }
        return
    }
    if (close) ToolButton(stringResource(R.string.whole), Modifier.weight(1f),
        ready && state.getBoolean("canDismiss")) { command("whole") }
    ToolButton(stringResource(R.string.enter_elements), Modifier.weight(if (close) 1f else 2f), ready, true) {
        if (broad) confirming = true else command("enterElements")
    }
}

@Composable
private fun RowScope.Entry(label: Int, enabled: Boolean, checked: Boolean? = null, click: () -> Unit) {
    val color = colorResource(when {
        !enabled -> R.color.tool_disabled
        checked == true -> R.color.tool_primary
        else -> R.color.tool_on_surface
    })
    val text = stringResource(label)
    val background = when (checked) {
        true -> colorResource(R.color.tool_selected)
        false -> MaterialTheme.colors.onSurface.copy(alpha = .045f)
        null -> androidx.compose.ui.graphics.Color.Transparent
    }
    Row(Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(background)
        .clickable(enabled, role = Role.Button, onClick = click).heightIn(min = 48.dp)
        .semantics { if (checked != null) selected = checked }
        .padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (checked == true) stringResource(R.string.op_selected, text) else text,
            Modifier.weight(1f), color = color, fontSize = 14.sp)
        Icon(painterResource(R.drawable.ic_tool_next), null, Modifier.size(18.dp), tint = color)
    }
}

@Composable
private fun Message(text: String, warning: Boolean, preview: Boolean, modifier: Modifier = Modifier) {
    Text(text, modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 5.dp)
        .semantics { liveRegion = LiveRegionMode.Polite },
        fontSize = 13.sp, color = colorResource(when {
            warning -> R.color.tool_warning
            preview -> R.color.tool_primary
            else -> R.color.tool_secondary
        }))
}
