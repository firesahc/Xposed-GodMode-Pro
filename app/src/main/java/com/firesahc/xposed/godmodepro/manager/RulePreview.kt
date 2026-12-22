package com.firesahc.xposed.godmodepro.manager

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import com.firesahc.xposed.godmodepro.storage.RuleManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

private val decoders = Semaphore(2)
private val thumbnails = object : LruCache<String, Bitmap>(4 * 1024 * 1024) {
    override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
}

private fun decode(bytes: ByteArray, thumbnail: Boolean): Bitmap? {
    if (bytes.size !in 1..RuleManager.MAX_PREVIEW_BYTES) return null
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    val edge = maxOf(options.outWidth, options.outHeight)
    if (options.outMimeType != "image/webp" || edge !in 1..1024) return null
    options.inJustDecodeBounds = false
    if (thumbnail) while (edge / options.inSampleSize > 320) options.inSampleSize *= 2
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
}

@Composable
internal fun rememberRulePreview(entry: RuleManager.Entry, thumbnail: Boolean): ImageBitmap? {
    if (!entry.hasPreview()) return null
    val context = LocalContext.current.applicationContext
    val rule = entry.rule()
    val id = rule.packageName() + "/" + rule.id()
    return key(id, thumbnail) {
        val initial = if (thumbnail) thumbnails.get(id) else null
        val preview by produceState<Bitmap?>(initial) {
            if (initial != null) return@produceState
            value = withContext(Dispatchers.IO) {
                decoders.withPermit {
                    try {
                        val bytes = RuleManager(context).preview(rule) ?: return@withPermit null
                        currentCoroutineContext().ensureActive()
                        decode(bytes, thumbnail)?.also { if (thumbnail) thumbnails.put(id, it) }
                    } catch (_: RuntimeException) {
                        currentCoroutineContext().ensureActive()
                        null
                    } catch (_: OutOfMemoryError) {
                        thumbnails.evictAll()
                        null
                    }
                }
            }
        }
        remember(preview) { preview?.asImageBitmap() }
    }
}
