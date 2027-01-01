package com.firesahc.xposed.godmodepro.manager

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import com.firesahc.xposed.godmodepro.preview.PreviewRegion
import com.firesahc.xposed.godmodepro.storage.RuleManager
import kotlin.math.ceil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

private val decoders = Semaphore(2)
private val thumbnails by lazy {
    object : LruCache<String, Bitmap>(4 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }
}

internal data class DetailPreview(val image: ImageBitmap, val region: PreviewRegion)

internal data class Crop(val x: Int, val y: Int, val width: Int, val height: Int) {
    fun thumbnailSampleSize(): Int {
        // BitmapFactory treats its default zero as 1, but division needs a positive divisor.
        var sample = 1
        val edge = maxOf(width, height)
        while (edge > 320 * sample) sample *= 2
        return sample
    }
}

// Round outwards so a thin or partially visible target never becomes an empty crop.
internal fun PreviewRegion.crop(width: Int, height: Int): Crop {
    val x = (left() * width).toInt().coerceAtMost(width - 1)
    val y = (top() * height).toInt().coerceAtMost(height - 1)
    return Crop(x, y, (ceil(right() * width).toInt() - x).coerceAtLeast(1),
        (ceil(bottom() * height).toInt() - y).coerceAtLeast(1))
}

private var previewGeneration by mutableIntStateOf(0)

internal fun invalidateRulePreviews() {
    previewGeneration++
    thumbnails.evictAll()
}

internal fun decodePreview(saved: RuleManager.Preview, thumbnail: Boolean): Bitmap? {
    val bytes = saved.webp()
    if (bytes.size !in 1..RuleManager.MAX_PREVIEW_BYTES) return null
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    val edge = maxOf(options.outWidth, options.outHeight)
    if (options.outMimeType != "image/webp" || edge !in 1..1024) return null
    options.inJustDecodeBounds = false
    if (thumbnail) {
        // Sample for the element, not the surrounding window.
        val crop = saved.region().crop(options.outWidth, options.outHeight)
        options.inSampleSize = crop.thumbnailSampleSize()
    }
    val image = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
    if (!thumbnail || saved.region().kind() != PreviewRegion.Kind.CONTEXT) return image
    val crop = saved.region().crop(image.width, image.height)
    val result = Bitmap.createBitmap(image, crop.x, crop.y, crop.width, crop.height)
    if (result !== image) image.recycle()
    return result
}

@Composable
internal fun rememberDetailPreview(entry: RuleManager.Entry): DetailPreview? =
    rememberPreview(entry, thumbnail = false)

@Composable
internal fun rememberRuleThumbnail(entry: RuleManager.Entry): ImageBitmap? =
    rememberPreview(entry, thumbnail = true)?.image

@Composable
private fun rememberPreview(entry: RuleManager.Entry, thumbnail: Boolean): DetailPreview? {
    if (!entry.hasPreview()) return null
    val context = LocalContext.current.applicationContext
    val rule = entry.rule()
    val generation = previewGeneration
    val id = generation.toString() + "/" + rule.packageName() + "/" + rule.id()
    return key(id, thumbnail) {
        val initial = if (thumbnail) thumbnails.get(id) else null
        val preview by produceState(initial?.let { DetailPreview(it.asImageBitmap(), PreviewRegion.TARGET) }) {
            if (initial != null) return@produceState
            val decoded = withContext(Dispatchers.IO) {
                decoders.withPermit {
                    try {
                        val saved = RuleManager(context).preview(rule) ?: return@withPermit null
                        currentCoroutineContext().ensureActive()
                        val image = decodePreview(saved, thumbnail) ?: return@withPermit null
                        currentCoroutineContext().ensureActive()
                        image to saved.region()
                    } catch (_: RuntimeException) {
                        currentCoroutineContext().ensureActive()
                        null
                    } catch (_: OutOfMemoryError) {
                        thumbnails.evictAll()
                        null
                    }
                }
            } ?: return@produceState
            if (generation != previewGeneration) return@produceState
            if (thumbnail) thumbnails.put(id, decoded.first)
            value = DetailPreview(decoded.first.asImageBitmap(), decoded.second)
        }
        preview
    }
}
