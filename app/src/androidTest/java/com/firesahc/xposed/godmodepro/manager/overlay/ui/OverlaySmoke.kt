package com.firesahc.xposed.godmodepro.manager.overlay

import android.app.Instrumentation
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.WindowManager.LayoutParams
import android.view.inspector.WindowInspector
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.*
import androidx.core.view.drawToBitmap
import com.firesahc.xposed.godmodepro.R
import java.util.concurrent.FutureTask

/** Opt in with -e overlay true on a disposable emulator with overlay access. No target IPC. */
object OverlaySmoke {
    @JvmStatic
    fun verify(test: Instrumentation) {
        val app = test.targetContext.applicationContext
        check(Settings.canDrawOverlays(app))
        val events = object : EditorWindow.Events {
            override fun finish(reason: Int) = error("unexpected stop $reason")
            override fun follow() = error("unexpected follow")
            override fun choose(id: String?) = error("unexpected choice")
            override fun runCommand(action: String) = error("unexpected command")
            override fun session() = 1L
        }
        fun <T> main(action: () -> T): T {
            val task = FutureTask { action() }
            test.runOnMainSync(task)
            return task.get()
        }
        fun roots() = WindowInspector.getGlobalWindowViews().filterIsInstance<ComposeView>()
            .filter { (it.layoutParams as? LayoutParams)?.type == LayoutParams.TYPE_APPLICATION_OVERLAY }
        fun ComposeView.nodes() = (getChildAt(0) as RootForTest).semanticsOwner
            .getAllSemanticsNodes(mergingEnabled = false).map { it.config }
        fun ComposeView.has(id: Int) = nodes().any { node ->
            node.getOrNull(SemanticsProperties.Text)?.any { it.text == app.getString(id) } == true
        }
        fun await(label: String, ready: ComposeView.() -> Boolean) {
            val until = SystemClock.elapsedRealtime() + 5000
            do {
                if (main { roots().singleOrNull()?.let { it.isLaidOut && it.isShown && it.ready() } == true }) return
                SystemClock.sleep(40)
            } while (SystemClock.elapsedRealtime() < until)
            error("Overlay did not reach $label")
        }
        // Capture only the synthetic panel, never the underlying display.
        fun snapshot(name: String) {
            val bitmap = main { roots().single().drawToBitmap() }
            app.cacheDir.resolve("overlay-$name.png").outputStream().use {
                check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
            }
        }
        val state = Bundle().apply {
            putString("page", "elements")
            putBoolean("editable", true)
            putBoolean("located", true)
            putString("selectionId", "sample")
            putString("selectionMode", "UNIQUE")
            putString("elementClass", "android.widget.TextView")
            putString("text", "广告")
            putString("elementText", "广告")
            putString("ruleClass", "android.widget.TextView")
            putString("ruleResource", "demo:id/label")
            putString("elementResource", "demo:id/label")
            putInt("candidateCount", 1)
            putInt("targetCount", 1)
            putBoolean("canPreview", true)
            putBoolean("canSave", true)
            putString("operation", "op:gone")
            putInt("total", 12)
            putInt("position", 3)
        }
        var window = main { EditorWindow(app, events) }
        try {
            main {
                window.show()
                window.render(app.packageName + ":123", state)
            }
            await("element") { has(R.string.app_name) && has(R.string.conditions) && has(R.string.modify) }
            snapshot("elements")
            val waiting = Bundle(state).apply {
                putString("selectionMode", "FEED_ROOT")
                putString("selectionId", java.util.UUID.randomUUID().toString())
                putBoolean("needsPreview", true)
                putBoolean("recovering", true)
                putBoolean("canPreview", false)
                putBoolean("canSave", false)
            }
            main { window.render(app.packageName + ":123", waiting) }
            await("rollback") {
                has(R.string.editor_range_wait) && has(R.string.editor_cancel_preview) &&
                    !has(R.string.editor_preview_range) && !has(R.string.block_element)
            }
            val offer = Bundle(waiting).apply { putString("recoveryTicket", java.util.UUID.randomUUID().toString()) }
            main { window.render(app.packageName + ":123", offer) }
            await("range offer") {
                has(R.string.editor_range_offer) && has(R.string.editor_preview_range) &&
                    !has(R.string.preview) && !has(R.string.block_element)
            }
            val range = Bundle(waiting).apply {
                remove("recovering")
                putBoolean("previewing", true)
                putBoolean("rangePreviewing", true)
                putBoolean("canSave", true)
            }
            main { window.render(app.packageName + ":123", range) }
            await("active range preview") {
                has(R.string.block_element) && nodes().any { node ->
                    node.getOrNull(SemanticsProperties.Text)?.any {
                        it.text.contains(app.getString(R.string.editor_range_active))
                    } == true
                }
            }
            main { window.render(app.packageName + ":123", state) }
            await("ordinary element") { has(R.string.preview) }
            val expanded = main { roots().single().width }
            main { window.fold(true) }
            await("fold") { width < expanded && !has(R.string.modify) }
            main { window.fold(false) }
            await("expand") { width == expanded && has(R.string.modify) }
            main { window.open(EditorPages.Panel.CONDITIONS) }
            await("conditions") { has(R.string.element_text) }
            snapshot("conditions")
            main { window.openInput("text") }
            fun ComposeView.input() = nodes().firstOrNull { it.getOrNull(SemanticsProperties.TestTag) == "conditionInput" }
            await("input") { hasWindowFocus() && input()?.getOrNull(SemanticsProperties.Focused) == true }
            main {
                val change = roots().single().input()!![SemanticsActions.SetText].action!!
                check(change(androidx.compose.ui.text.AnnotatedString("draft")))
                val old = window
                window = EditorWindow(app, events)
                window.replace(old)
            }
            await("restored draft") {
                hasWindowFocus() && input()?.getOrNull(SemanticsProperties.EditableText)?.text == "draft"
            }
            main {
                val next = Bundle(state).apply { putString("selectionId", "other") }
                window.render(app.packageName + ":123", next)
                check(!window.editing())
                window.apply("text:EXACT:draft") // No command may escape the previous input.
            }
            await("released focus") {
                (layoutParams as LayoutParams).flags and LayoutParams.FLAG_NOT_FOCUSABLE != 0 && has(R.string.element_text)
            }
            main { window.back() }
            await("returned to elements") { has(R.string.modify) }
            main { window.openOperation(false) }
            await("operation") { has(R.string.op_apply) }
            snapshot("modify")
            main { window.picking(true) }
            main { check(!roots().single().isShown); window.picking(false) }
            await("visible again") { has(R.string.op_apply) }
            main {
                val id = app.packageName + ":123"
                val original = Bundle(state).apply {
                    putLong("windowId", 1)
                    putBoolean("imageCapable", true)
                }
                window.render(id, original)
                window.openOperation(false)
                window.picking(true)
                fun request() = EditorCommands.ImageRequest("ticket", events.session()).apply {
                    check(accept("ticket", events.session(), null))
                }
                val restored = Bundle(original).apply { putString("restoredPick", "ticket") }
                check(!window.picked(request(), id, original))
                check(!window.picked(request(), "other", restored))
                check(!window.picked(request(), id, Bundle(restored).apply { putLong("windowId", 2) }))
                check(!window.picked(request(), id, Bundle(restored).apply { putString("selectionId", "other") }))
                check(!window.picked(request(), id, Bundle(restored).apply { putString("selectionMode", "FEED_ROOT") }))
                check(!window.picked(request(), id, Bundle(restored).apply { putBoolean("imageCapable", false) }))
                check(!window.picked(request(), id, Bundle(restored).apply { putBoolean("editable", false) }))
                check(window.picked(request(), id, restored))
                window.render(id, restored)
                window.picking(false)
                check(window.editing())
                window.picking(true)
                val lost = Bundle().apply {
                    putString("page", "windows")
                    putString("reselectTicket", "ticket")
                }
                check(!window.picked(request(), id, lost))
                window.render(id, lost)
                window.picking(false)
                window.render(id, Bundle(original).apply { putString("selectionId", "new") })
                check(!window.editing())
                window.resumeInput()
                check(window.editing())
            }
        } finally {
            main { window.close(); window.close(); check(roots().isEmpty()) }
        }
    }
}
