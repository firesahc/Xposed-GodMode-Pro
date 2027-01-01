package com.firesahc.xposed.godmodepro.manager.overlay

import com.firesahc.xposed.godmodepro.ipc.EditorCommand

import android.content.res.ColorStateList
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.SeekBar
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Icon
import androidx.compose.material.ripple
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.firesahc.xposed.godmodepro.R

/** Each gesture belongs to one candidate version. Only a release asks for a full draft. */
internal class NavigationGesture(
    private val command: (String) -> Unit,
    private val showPosition: (Int) -> Unit,
    private val schedule: (Long, Runnable) -> () -> Unit
) {
    private var pending: (() -> Unit)? = null
    private var version = 0L
    private var total = 0
    private var position = -1
    private var enabled = false
    var direction = 0
        private set
    var tracking = false
        private set

    fun render(current: Long, count: Int, index: Int, allow: Boolean) {
        if (tracking && current == version && allow) return
        cancel()
        version = current
        total = count
        enabled = allow
        move(index)
    }

    private fun move(index: Int) {
        position = index
        showPosition(index)
    }

    fun accepts(current: Long) = enabled && version == current

    fun start(delta: Int) {
        if (!enabled || tracking) return
        direction = delta
        tracking = true
        if (delta != 0) step()
    }

    private fun step() {
        val next = position.coerceAtLeast(0) + direction
        if (next !in 0 until total) return finish()
        move(next)
        command(EditorCommand.coordinate("seek", version, position))
        if (tracking) pending = schedule(125, Runnable(::step))
    }

    fun progress(index: Int) {
        if (!enabled || direction != 0 || index !in 0 until total) return
        move(index)
        if (!tracking) {
            // Accessibility and keyboard changes have no touch lifecycle.
            command(EditorCommand.coordinate("finish", version, position))
        } else if (pending == null) {
            pending = schedule(48, Runnable {
                pending = null
                command(EditorCommand.coordinate("seek", version, position))
            })
        }
    }

    fun finish() {
        if (!tracking) return
        cancel()
        command(EditorCommand.coordinate("finish", version, position.coerceAtLeast(0)))
    }

    fun cancel() {
        enabled = false
        pending?.invoke()
        pending = null
        direction = 0
        tracking = false
    }
}

internal class ElementNavigator(private val command: (String) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private var epoch by mutableIntStateOf(0)
    var position by mutableIntStateOf(-1)
        private set
    private val gesture = NavigationGesture(command, { position = it }) { delay, task ->
        main.postDelayed(task, delay)
        return@NavigationGesture { main.removeCallbacks(task) }
    }

    fun tracking() = gesture.tracking
    fun cancel() {
        gesture.cancel()
        epoch++
    }
    fun finish() = gesture.finish()
    fun render(state: Bundle, enabled: Boolean) =
        gesture.render(state.getLong("version"), state.getInt("total"), state.getInt("position", -1), enabled)

    @Composable
    fun Content(state: Bundle, enabled: Boolean) {
        val total = state.getInt("total")
        val confirmed = state.getInt("position", -1)
        // Only replace the gesture targets when the candidate set changes.
        val version = state.getLong("version")
        val current = epoch
        key(version, current) {
            val active = { current == epoch && gesture.accepts(version) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Arrow(-1, enabled && confirmed > 0, active)
                // Native SeekBar preserves integer keyboard/accessibility steps and touch start/stop.
                AndroidView(
                    modifier = Modifier.weight(1f).height(48.dp),
                    factory = { context ->
                        SeekBar(context).apply {
                            contentDescription = context.getString(R.string.slider_description)
                            thumbTintList = ColorStateList.valueOf(context.getColor(R.color.tool_primary))
                            progressTintList = thumbTintList
                            progressBackgroundTintList = ColorStateList.valueOf(context.getColor(R.color.tool_outline))
                            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                                override fun onStartTrackingTouch(bar: SeekBar) {
                                    if (active()) gesture.start(0)
                                }
                                override fun onStopTrackingTouch(bar: SeekBar) {
                                    if (active() && gesture.direction == 0) finish()
                                }
                                override fun onProgressChanged(bar: SeekBar, index: Int, user: Boolean) {
                                    if (user && bar.isEnabled && active()) gesture.progress(index)
                                }
                            })
                        }
                    },
                    onReset = null,
                    onRelease = { it.setOnSeekBarChangeListener(null) },
                    update = { bar ->
                        bar.isEnabled = enabled && total > 1
                        bar.max = (total - 1).coerceAtLeast(0)
                        bar.progress = position.coerceAtLeast(0)
                    }
                )
                Arrow(1, enabled && confirmed + 1 < total, active)
            }
        }
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    private fun Arrow(delta: Int, enabled: Boolean, active: () -> Boolean) {
        val source = remember { MutableInteractionSource() }
        val step = if (delta > 0) "next" else "prev"
        var pressed by remember { mutableStateOf(false) }
        LaunchedEffect(source) {
            source.interactions.collect { event ->
                when (event) {
                    is PressInteraction.Press -> pressed = true
                    is PressInteraction.Release, is PressInteraction.Cancel -> {
                        pressed = false
                        if (active() && gesture.direction == delta) finish()
                    }
                }
            }
        }
        Box(Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)).combinedClickable(
            interactionSource = source, indication = ripple(), enabled = enabled, role = Role.Button,
            onLongClick = {
                if (active() && !tracking()) {
                    if (pressed) gesture.start(delta) else command(step)
                }
            },
            onClick = { if (active() && !tracking()) command(step) }
        ), contentAlignment = Alignment.Center) {
            Icon(painterResource(if (delta > 0) R.drawable.ic_tool_next else R.drawable.ic_tool_prev),
                stringResource(if (delta > 0) R.string.next else R.string.previous),
                tint = colorResource(if (enabled) R.color.tool_on_surface else R.color.tool_disabled))
        }
    }
}
