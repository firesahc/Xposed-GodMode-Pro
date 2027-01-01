package com.firesahc.xposed.godmodepro.manager.overlay

import android.content.Context
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.firesahc.xposed.godmodepro.R
import com.firesahc.xposed.godmodepro.ipc.OperationCommand
import com.firesahc.xposed.godmodepro.rule.Rule
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Base64

/** Applying a local form updates only the target-side draft. */
internal class EditorOperation(
    private val context: Context, private val submit: (String) -> Unit, private val pick: () -> Unit
) {
    // Only these entries may be explicitly carried over after reselecting an image target.
    data class Input(
        val width: TextFieldValue = TextFieldValue(),
        val height: TextFieldValue = TextFieldValue(),
        val opacity: TextFieldValue = TextFieldValue(),
        val size: TextFieldValue = TextFieldValue(),
        val replacement: TextFieldValue = TextFieldValue(),
        val image: String? = null
    )

    data class Original(
        val width: Int? = null, val height: Int? = null, val opacity: String? = null,
        val size: String? = null, val text: String? = null
    )

    var original by mutableStateOf(Original())
        private set
    var fields by mutableStateOf(Input())
    var error by mutableStateOf<String?>(null)
        private set
    var textCapable by mutableStateOf(false)
        private set
    var imageCapable by mutableStateOf(false)
        private set
    private var draftText by mutableStateOf<String?>(null)
    private var selectedRemoval by mutableStateOf<String?>(null)
    private var removing by mutableStateOf(false)
    private var configured by mutableStateOf(false)
    private var submitting by mutableStateOf(false)
    private val busy get() = submitting
    private var preview by mutableStateOf<ImageBitmap?>(null)

    fun removing() = removing
    fun setBusy(busy: Boolean) { submitting = busy }
    fun showError(message: String) { error = message }

    fun load(command: String?, removing: Boolean, state: Bundle) {
        val patch = if (removing || command == null) null else OperationCommand.decode(command) as? Rule.Modify
        clearSensitiveInput()
        submitting = false
        this.removing = removing
        selectedRemoval = command?.takeIf { removing && (it == "op:gone" || it == "op:invisible") }
        configured = patch != null || selectedRemoval != null
        textCapable = !removing && state.getBoolean("textCapable")
        imageCapable = !removing && state.getBoolean("imageCapable")
        if (removing) return
        original = Original(
            if (state.containsKey("originalWidth")) state.getInt("originalWidth") else null,
            if (state.containsKey("originalHeight")) state.getInt("originalHeight") else null,
            if (state.containsKey("originalAlpha")) percent(state.getFloat("originalAlpha")) else null,
            if (textCapable && state.containsKey("originalTextSize")) sizeSp(state.getFloat("originalTextSize")) else null,
            if (textCapable) state.getString("originalText") else null
        )
        draftText = if (textCapable) patch?.text() else null
        fields = Input(
            width = TextFieldValue(patch?.width()?.toString().orEmpty()),
            height = TextFieldValue(patch?.height()?.toString().orEmpty()),
            opacity = TextFieldValue(patch?.alpha()?.let(::percent).orEmpty()),
            size = TextFieldValue(if (textCapable) patch?.textSize()?.toString().orEmpty() else ""),
            replacement = TextFieldValue((draftText ?: original.text).orEmpty().limit(512))
        )
        if (imageCapable) setImage(patch?.image())
    }

    private fun sizeSp(px: Float): String {
        val metrics = context.resources.displayMetrics
        val sp = if (Build.VERSION.SDK_INT >= 34) TypedValue.deriveDimension(TypedValue.COMPLEX_UNIT_SP, px, metrics)
            else px / TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 1f, metrics)
        return BigDecimal.valueOf(sp.toDouble()).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
    }

    fun clearSensitiveInput() {
        original = Original()
        draftText = null
        fields = Input()
        preview = null
        error = null
    }

    fun input() = fields.copy(width = fields.width.copy(composition = null),
        height = fields.height.copy(composition = null), opacity = fields.opacity.copy(composition = null),
        size = fields.size.copy(composition = null), replacement = fields.replacement.copy(composition = null))

    fun inputWithPickedImage(image: String?) = input().copy(image = image ?: fields.image)

    fun restoreInput(input: Input) {
        fields = input
        setImage(input.image)
    }

    fun restore(old: EditorOperation) {
        original = old.original
        draftText = old.draftText
        selectedRemoval = old.selectedRemoval
        removing = old.removing
        configured = old.configured
        textCapable = old.textCapable
        imageCapable = old.imageCapable
        fields = old.input()
        preview = old.preview
        error = old.error
        submitting = old.busy
    }

    fun setImage(encoded: String?) {
        val bitmap = encoded?.let {
            val bytes = try { Base64.getDecoder().decode(it) } catch (_: IllegalArgumentException) { null }
            bytes?.let { data -> BitmapFactory.decodeByteArray(data, 0, data.size) }
                ?: return showError(context.getString(R.string.op_import_error))
        }
        fields = fields.copy(image = encoded)
        preview = bitmap?.asImageBitmap()
        error = null
    }

    private fun replacement(value: String): String? = when {
        !textCapable -> null
        value == draftText -> draftText
        value == original.text || original.text == null && value.isEmpty() -> null
        else -> value
    }

    fun applyModify() {
        if (busy || removing) return
        val action = try {
            val size = if (textCapable) fields.size.decimal() else null
            if (size != null && !(size > 0 && size <= 512)) return showError(context.getString(R.string.op_size_error))
            OperationCommand.encode(Rule.Modify(fields.width.integer(), fields.height.integer(),
                fields.opacity.decimal()?.div(100f), size, replacement(fields.replacement.text),
                if (imageCapable) fields.image else null))
        } catch (_: IllegalArgumentException) {
            return showError(context.getString(R.string.op_error))
        }
        error = null
        submit(action)
    }

    fun remove(keep: Boolean) {
        if (!busy && removing) submit(if (keep) "op:invisible" else "op:gone")
    }

    fun clearSelection() { if (!busy && configured) submit("op:clear") }
    fun pickImage() { if (!busy && imageCapable) pick() }

    @Composable
    fun Content() {
        Column(Modifier.fillMaxWidth()) {
            if (removing) {
                Removal(false, R.string.remove_gone, R.string.remove_gone_hint)
                ToolDivider()
                Removal(true, R.string.remove_keep, R.string.remove_keep_hint)
            } else Modify()
            error?.let { FormError(it) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (configured) ToolButton(stringResource(R.string.op_clear_selection),
                    Modifier.weight(1f).testTag("clearSelection"), enabled = !busy, onClick = ::clearSelection)
                if (!removing) ToolButton(stringResource(R.string.op_apply), Modifier.weight(1f).testTag("applyModify"),
                    enabled = !busy, primary = true, onClick = ::applyModify)
            }
        }
    }

    @Composable
    private fun Removal(keep: Boolean, title: Int, hint: Int) {
        val active = selectedRemoval == (if (keep) "op:invisible" else "op:gone")
        ToolButton(stringResource(title), Modifier.fillMaxWidth().testTag(if (keep) "removeKeep" else "removeGone"),
            enabled = !busy, selected = active) { remove(keep) }
        FormHint(stringResource(hint))
    }

    @Composable
    private fun Modify() {
        FormHint(stringResource(R.string.op_hint))
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth < 240.dp || LocalDensity.current.fontScale >= 1.3f) {
                Column { Width(); Height() }
            } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) { Width() }
                Column(Modifier.weight(1f)) { Height() }
            }
        }
        NumberField(R.string.op_percent, "opacity", fields.opacity, original.opacity, KeyboardType.Decimal) {
            fields = fields.copy(opacity = it)
        }
        if (textCapable) {
            NumberField(R.string.op_size, "fontSize", fields.size, original.size, KeyboardType.Decimal) {
                fields = fields.copy(size = it)
            }
            val label = stringResource(R.string.op_text_section)
            ToolHeading(label)
            EditorField(fields.replacement, { fields = fields.copy(replacement = it) }, label, stringResource(R.string.op_text),
                512, Modifier.testTag("replacement"), enabled = !busy, lines = 4)
            FormHint(stringResource(if (original.text == null) R.string.op_text_missing else R.string.op_text_hint))
        }
        if (imageCapable) ImageSection()
        Spacer(Modifier.height(6.dp))
    }

    @Composable
    private fun Width() = NumberField(R.string.op_width, "widthPx", fields.width, original.width) {
        fields = fields.copy(width = it)
    }

    @Composable
    private fun Height() = NumberField(R.string.op_height, "heightPx", fields.height, original.height) {
        fields = fields.copy(height = it)
    }

    @Composable
    private fun NumberField(title: Int, tag: String, value: TextFieldValue, original: Any?,
                            type: KeyboardType = KeyboardType.Number, change: (TextFieldValue) -> Unit) {
        val label = stringResource(title)
        val hint = if (original == null) stringResource(R.string.op_unchanged)
            else stringResource(R.string.op_original, original.toString())
        ToolHeading(label)
        EditorField(value, { next ->
            val decimal = type == KeyboardType.Decimal
            if (next.text.all { it.isDigit() || decimal && (it == '.' || it == ',') } &&
                next.text.count { it == '.' || it == ',' } <= 1) change(next)
        }, label, hint, 12, Modifier.testTag(tag), enabled = !busy, type = type)
    }

    @Composable
    private fun ImageSection() {
        ToolHeading(stringResource(R.string.op_image))
        val bitmap = preview
        if (bitmap != null) {
            Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Image(bitmap, null, Modifier.size(56.dp))
                Text(stringResource(R.string.op_dimensions, bitmap.width, bitmap.height), Modifier.padding(start = 12.dp),
                    fontSize = 13.sp, color = colorResource(R.color.tool_secondary))
            }
        }
        Row(Modifier.fillMaxWidth()) {
            ToolButton(stringResource(if (bitmap == null) R.string.op_pick else R.string.op_change),
                Modifier.weight(1f).testTag("pickImage"), enabled = !busy, onClick = ::pickImage)
            if (bitmap != null) ToolButton(stringResource(R.string.op_remove_image),
                Modifier.weight(1f).testTag("removeImage"), enabled = !busy) { setImage(null) }
        }
    }
}

private fun TextFieldValue.integer() = text.takeIf { it.isNotEmpty() }?.toInt()
private fun TextFieldValue.decimal() = text.takeIf { it.isNotEmpty() }?.replace(',', '.')?.toFloat()
private fun percent(alpha: Float): String =
    BigDecimal(alpha.toString()).movePointRight(2).stripTrailingZeros().toPlainString()
