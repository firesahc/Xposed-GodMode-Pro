package com.firesahc.xposed.godmodepro.manager

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.firesahc.xposed.godmodepro.R
import com.firesahc.xposed.godmodepro.preview.PreviewRegion.Kind
import com.firesahc.xposed.godmodepro.storage.RuleManager
import kotlin.math.roundToInt

@Composable
internal fun RuleScreenshot(entry: RuleManager.Entry) {
    val rule = entry.rule()
    var fullscreen by rememberSaveable(rule.id()) { mutableStateOf(false) }
    var marked by rememberSaveable(rule.id()) { mutableStateOf(true) }
    val preview = rememberDetailPreview(entry) ?: return
    val ratio = preview.image.width.toFloat() / preview.image.height
    val open = stringResource(R.string.preview_fullscreen)
    val toggle = stringResource(if (marked) R.string.preview_hide_mark else R.string.preview_show_mark)
    val hasMark = preview.region.kind() != Kind.TARGET
    Column(Modifier.padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = { fullscreen = true }) { Text(open) }
            if (hasMark) TextButton(onClick = { marked = !marked }) { Text(toggle) }
        }
        // Constrain very narrow legacy captures without cropping them.
        Screenshot(preview, rule.label(), marked, Modifier.fillMaxWidth()
            .aspectRatio(ratio.coerceAtLeast(0.4f))
            .clickable(onClickLabel = open) { fullscreen = true })
    }
    if (fullscreen) Dialog(
        onDismissRequest = { fullscreen = false },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        var viewport by remember { mutableStateOf(IntSize.Zero) }
        var view by remember(viewport) { mutableStateOf(ZoomView()) }
        val zoom = view.scale
        fun transform(focus: Offset, pan: Offset, factor: Float) {
            view = view.transform(viewport.toSize(), ratio, focus, pan, factor)
        }
        Column(Modifier.fillMaxSize().background(Color.Black).windowInsetsPadding(WindowInsets.safeDrawing)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { fullscreen = false }) {
                    Icon(Icons.Default.Close, stringResource(R.string.preview_close), tint = Color.White)
                }
                Spacer(Modifier.weight(1f))
                if (hasMark) TextButton(onClick = { marked = !marked }) { Text(toggle, color = Color.White) }
                TextButton(enabled = zoom > 1f, onClick = { transform(viewport.toSize().center, Offset.Zero, 0.5f) }) {
                    Text(stringResource(R.string.preview_zoom_out), color = if (zoom > 1f) Color.White else Color.Gray)
                }
                TextButton(enabled = zoom < 8f, onClick = { transform(viewport.toSize().center, Offset.Zero, 2f) }) {
                    Text(stringResource(R.string.preview_zoom_in), color = if (zoom < 8f) Color.White else Color.Gray)
                }
            }
            Screenshot(preview, rule.label(), marked, Modifier.fillMaxWidth().weight(1f)
                .onSizeChanged { viewport = it }
                .pointerInput(viewport) {
                    detectTapGestures(onDoubleTap = { transform(it, Offset.Zero, if (zoom > 1f) 1f / zoom else 2.5f) })
                }
                .pointerInput(viewport) {
                    detectTransformGestures { focus, pan, factor, _ -> transform(focus, pan, factor) }
                }, zoom, view.offset)
        }
    }
}

internal data class ZoomView(val scale: Float = 1f, val offset: Offset = Offset.Zero) {
    fun transform(viewport: Size, ratio: Float, focus: Offset, pan: Offset, factor: Float): ZoomView {
        val next = (scale * factor).coerceIn(1f, 8f)
        if (next == 1f) return ZoomView()
        val anchor = focus - viewport.center
        val proposed = anchor + (offset - anchor) * (next / scale) + pan
        val bounds = fittedSize(viewport, ratio) * next
        val dx = ((bounds.width - viewport.width) / 2).coerceAtLeast(0f)
        val dy = ((bounds.height - viewport.height) / 2).coerceAtLeast(0f)
        return ZoomView(next, Offset(proposed.x.coerceIn(-dx, dx), proposed.y.coerceIn(-dy, dy)))
    }
}

private fun fittedSize(viewport: Size, ratio: Float): Size {
    val width = minOf(viewport.width, viewport.height * ratio)
    return Size(width, width / ratio)
}

@Composable
private fun Screenshot(preview: DetailPreview, label: String, marked: Boolean, modifier: Modifier,
                       zoom: Float = 1f, offset: Offset = Offset.Zero) {
    Canvas(modifier.clipToBounds().semantics { contentDescription = label }) {
        val image = preview.image
        val fitted = fittedSize(size, image.width.toFloat() / image.height) * zoom
        val origin = center + offset - fitted.center
        drawImage(image, dstOffset = IntOffset(origin.x.roundToInt(), origin.y.roundToInt()),
            dstSize = IntSize(fitted.width.roundToInt().coerceAtLeast(1), fitted.height.roundToInt().coerceAtLeast(1)))
        val region = preview.region
        if (!marked || region.kind() == Kind.TARGET) return@Canvas
        val start = origin + Offset(fitted.width * region.left(), fitted.height * region.top())
        val area = Size(fitted.width * (region.right() - region.left()),
            fitted.height * (region.bottom() - region.top()))
        val stroke = minOf(2.dp.toPx(), area.minDimension / 2)
        if (region.kind() == Kind.CONTEXT) drawRect(Color.Red.copy(alpha = 0.3f), start, area)
        drawRect(Color.Red, start + Offset(stroke / 2, stroke / 2),
            Size(area.width - stroke, area.height - stroke), style = Stroke(stroke))
    }
}
