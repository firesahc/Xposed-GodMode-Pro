package com.firesahc.xposed.godmodepro.manager.overlay

import android.content.Context
import android.os.Bundle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.firesahc.xposed.godmodepro.R
import com.firesahc.xposed.godmodepro.ipc.OperationCommand
import com.firesahc.xposed.godmodepro.rule.Rule

/** Exercises the two Compose form models and their callbacks without a live grant. */
object EditorFormSmoke {
    @JvmStatic
    fun verify(context: Context, png: String) {
        val commands = mutableListOf<String>()
        fun form() = EditorOperation(context, { commands.add(it) }, { commands.add("pick") })
        fun patch() = OperationCommand.decode(commands.last()) as Rule.Modify
        val target = Bundle().apply {
            putBoolean("imageCapable", true)
            putInt("originalWidth", 320)
            putInt("originalHeight", 180)
            putFloat("originalAlpha", 0.75f)
        }
        val first = form()
        first.load(null, true, target)
        check(first.removing() && commands.isEmpty())
        first.clearSelection()
        first.remove(true)
        check(commands == listOf("op:invisible"))
        first.load(commands.single(), false, target)
        check(!first.removing() && first.imageCapable && !first.textCapable)
        check(first.original.width == 320 && first.original.height == 180 && first.original.opacity == "75")
        first.applyModify()
        check(first.error != null && commands.size == 1)
        first.fields = first.fields.copy(width = TextFieldValue("0"), height = TextFieldValue("120"),
            opacity = TextFieldValue("101"))
        first.applyModify()
        check(first.error != null && commands.size == 1)
        first.fields = first.fields.copy(opacity = TextFieldValue("50"))
        first.pickImage()
        check(commands == listOf("op:invisible", "pick"))
        val recoverable = first.inputWithPickedImage(png)
        check(first.fields.image == null && recoverable.image == png)
        first.setImage(png)
        check(first.inputWithPickedImage(null) == recoverable)
        first.setBusy(true)
        val next = form()
        next.restore(first)
        first.clearSensitiveInput()
        next.applyModify()
        next.pickImage()
        check(commands.size == 2 && first.fields.image == null)
        next.setBusy(false)
        next.applyModify()
        check(commands.size == 3 && commands.last().startsWith("op:modify:"))
        val image = patch()
        check(image.image() == png && image.width() == 0 && image.height() == 120)
        check(image.alpha() == 0.5f && image.text() == null && image.textSize() == null)
        next.load(commands.last(), false, target)
        check(next.fields.opacity.text == "50")
        next.setImage(null)
        check(commands.size == 3)
        next.applyModify()
        check(patch().image() == null && patch().width() == 0)
        next.clearSelection()
        check(commands.size == 5 && commands.last() == "op:clear")
        target.putInt("originalWidth", 640)
        next.load(null, false, target)
        check(next.fields.image == null)
        next.restoreInput(recoverable)
        check(next.fields.image == png && next.fields.width.text == "0" && next.original.width == 640)

        target.putBoolean("imageCapable", false)
        target.putBoolean("textCapable", true)
        target.putString("originalText", "原文")
        target.putFloat("originalTextSize", 36f)
        next.load(null, false, target)
        check(!next.imageCapable && next.textCapable && next.fields.replacement.text == "原文")
        next.fields = next.fields.copy(opacity = TextFieldValue("100"), size = TextFieldValue("513"))
        next.applyModify()
        check(commands.size == 5 && next.error == context.getString(R.string.op_size_error))
        next.fields = next.fields.copy(size = TextFieldValue())
        next.applyModify()
        val opaque = patch()
        check(opaque.alpha() == 1f && opaque.text() == null && opaque.width() == null && opaque.image() == null)
        next.fields = next.fields.copy(opacity = TextFieldValue("0"), size = TextFieldValue("16,0"),
            replacement = TextFieldValue(""))
        first.restore(next)
        check(commands.size == 6)
        first.applyModify()
        val cleared = patch()
        check(cleared.alpha() == 0f && cleared.text() == "" && cleared.textSize() == 16f)
        first.load(commands.last(), false, target)
        check(first.fields.replacement.text.isEmpty())
        target.remove("originalText")
        first.load(null, false, target)
        first.fields = first.fields.copy(width = TextFieldValue("64"))
        first.applyModify()
        check(commands.size == 8 && patch().text() == null)
        first.load(null, false, Bundle.EMPTY)
        check(!first.textCapable && !first.imageCapable)
        conditions()
    }

    private fun conditions() {
        val events = mutableListOf<String>()
        fun form() = EditorInput({ events.add("cancel") }, { events.add(it) })
        val first = form()
        first.load("text", Bundle().apply {
            putString("text", "原文")
            putString("textValue", "匹配内容")
            putString("textMode", "PREFIX")
        })
        check(first.value.text == "匹配内容" && first.value.selection == TextRange(0, 4))
        first.update(TextFieldValue("   "))
        first.choose("EXACT")
        check(events.isEmpty() && first.invalid)
        first.update(TextFieldValue("  内容  ", TextRange(2)))
        val next = form()
        next.restore(first)
        first.clear()
        check(!next.invalid && next.value.selection == TextRange(2))
        next.choose("SUFFIX")
        check(events.single() == "text:SUFFIX:内容")
        next.load("description", Bundle.EMPTY)
        next.choose("IGNORE")
        check(events.last() == "description:IGNORE:")
        next.clear()
        check(next.value.text.isEmpty())
    }
}
