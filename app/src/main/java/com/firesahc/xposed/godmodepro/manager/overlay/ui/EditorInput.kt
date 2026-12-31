package com.firesahc.xposed.godmodepro.manager.overlay

import android.os.Bundle
import android.view.inputmethod.EditorInfo
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.firesahc.xposed.godmodepro.R

/** Keep the draft in the window session, including while the panel is folded. */
internal class EditorInput(private val cancel: () -> Unit, private val apply: (String) -> Unit) {
    private var key by mutableStateOf("")
    private var mode by mutableStateOf("")
    var value by mutableStateOf(TextFieldValue())
        private set
    var invalid by mutableStateOf(false)
        private set

    fun load(key: String, state: Bundle) {
        this.key = key
        mode = state.getString(key + "Mode").orEmpty()
        val initial = (state.getString(key + "Value") ?: state.getString(key)).orEmpty().limit(256)
        update(TextFieldValue(initial, TextRange(0, initial.length)))
    }

    fun clear() {
        key = ""
        mode = ""
        update(TextFieldValue())
    }

    fun restore(old: EditorInput) {
        key = old.key
        mode = old.mode
        value = old.value.copy(composition = null)
        invalid = old.invalid
    }

    fun update(next: TextFieldValue) {
        value = next
        invalid = false
    }

    fun choose(next: String) {
        if (key.isEmpty()) return
        // Match the original Java String.trim() without discarding Unicode spaces.
        val text = if (next == "IGNORE") "" else value.text.trim { it.code <= 32 }
        invalid = next != "IGNORE" && text.isEmpty()
        if (!invalid) apply("$key:$next:$text")
    }

    @Composable
    fun Content() {
        val focus = remember { FocusRequester() }
        val keyboard = LocalSoftwareKeyboardController.current
        val label = stringResource(if (key == "text") R.string.element_text else R.string.element_description)
        EditorField(value, ::update, label, label, 256, Modifier.focusRequester(focus).testTag("conditionInput"))
        LaunchedEffect(key) {
            focus.requestFocus()
            keyboard?.show()
        }
        if (invalid) FormError(stringResource(R.string.condition_value))
        val active = modes.firstOrNull { it.first == mode }
        FormHint(if (active == null) stringResource(R.string.editor_mode_ignored)
            else stringResource(R.string.editor_mode_active, stringResource(active.second)))
        BoxWithConstraints(Modifier.fillMaxWidth().border(1.dp, colorResource(R.color.tool_outline),
            RoundedCornerShape(12.dp)).padding(2.dp)) {
            if (maxWidth < 240.dp || LocalDensity.current.fontScale >= 1.3f) {
                Column { ModeRow(modes.take(2)); ModeRow(modes.drop(2)) }
            } else ModeRow(modes)
        }
        ToolDivider()
        Row {
            ToolButton(stringResource(R.string.ignore_condition), Modifier.weight(1f).testTag("ignore")) { choose("IGNORE") }
            ToolButton(stringResource(R.string.cancel), Modifier.weight(1f).testTag("cancelCondition"), onClick = cancel)
        }
    }

    @Composable
    private fun ModeRow(items: List<Pair<String, Int>>) {
        Row(Modifier.fillMaxWidth()) {
            for ((id, label) in items) ToolButton(stringResource(label), Modifier.weight(1f).testTag(id.lowercase()),
                selected = mode == id) { choose(id) }
        }
    }
}

private val modes = listOf("EXACT" to R.string.mode_exact, "CONTAINS" to R.string.mode_contains,
    "PREFIX" to R.string.mode_prefix, "SUFFIX" to R.string.mode_suffix)

internal fun String.limit(max: Int): String = when {
    length <= max -> this
    this[max - 1].isHighSurrogate() -> take(max - 1)
    else -> take(max)
}

@Composable
internal fun FormHint(text: String) {
    Text(text, Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
        color = colorResource(R.color.tool_secondary), fontSize = 13.sp)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FormError(message: String) {
    val request = remember { BringIntoViewRequester() }
    Text(message, Modifier.bringIntoViewRequester(request).semantics { liveRegion = LiveRegionMode.Polite }
        .padding(8.dp), color = colorResource(R.color.tool_warning), fontSize = 13.sp)
    LaunchedEffect(message) {
        withFrameNanos { }
        request.bringIntoView()
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun EditorField(
    value: TextFieldValue, change: (TextFieldValue) -> Unit, label: String, hint: String, limit: Int,
    modifier: Modifier = Modifier, enabled: Boolean = true, type: KeyboardType = KeyboardType.Text,
    lines: Int = 1
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    val primary = colorResource(R.color.tool_primary)
    val outline = if (focused) primary else colorResource(R.color.tool_outline)
    val color = colorResource(if (enabled) R.color.tool_on_surface else R.color.tool_disabled)
    InterceptPlatformTextInput({ request, session ->
        session.startInputMethod { attributes ->
            request.createInputConnection(attributes).also {
                attributes.imeOptions = attributes.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                if (type == KeyboardType.Text) {
                    attributes.inputType = attributes.inputType or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                }
            }
        }
    }) {
        BasicTextField(value, { next ->
            if (next.text.length <= limit) change(next)
            else if (value.selection.length == value.text.length) change(next.copy(text = next.text.limit(limit)))
        }, modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }
            .semantics { contentDescription = label }
            .border(1.dp, outline, shape).heightIn(min = 48.dp),
            enabled = enabled, singleLine = lines == 1, maxLines = lines,
            keyboardOptions = KeyboardOptions(keyboardType = type, autoCorrectEnabled = false),
            cursorBrush = SolidColor(primary), textStyle = TextStyle(color = color, fontSize = 14.sp),
            decorationBox = { field ->
                Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.CenterStart) {
                    if (value.text.isEmpty()) Text(hint, color = colorResource(R.color.tool_secondary), fontSize = 13.sp)
                    field()
                }
            })
    }
}
