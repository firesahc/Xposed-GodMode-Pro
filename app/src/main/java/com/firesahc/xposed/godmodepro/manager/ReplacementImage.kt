package com.firesahc.xposed.godmodepro.manager

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.graphics.scale
import com.firesahc.xposed.godmodepro.R
import java.io.ByteArrayOutputStream
import java.util.Base64
import kotlin.math.roundToInt

@Composable
internal fun ReplacementThumbnail(encoded: String) {
    val bitmap = remember(encoded) {
        val bytes = Base64.getDecoder().decode(encoded)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
    }
    if (bitmap != null) Image(bitmap, stringResource(R.string.op_image),
        Modifier.padding(horizontal = 16.dp).size(56.dp))
}

/** Decode only the bounded image needed for one Modify field, off the main thread. */
@Throws(java.io.IOException::class)
internal fun importIcon(source: ImageDecoder.Source): String? {
    var bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        val size = info.size
        val ratio = (256f / maxOf(size.width, size.height)).coerceAtMost(1f)
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.setTargetSize((size.width * ratio).roundToInt().coerceAtLeast(1),
            (size.height * ratio).roundToInt().coerceAtLeast(1))
    }
    try {
        while (true) {
            val stream = ByteArrayOutputStream()
            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) return null
            if (stream.size() <= 3072) return Base64.getEncoder().encodeToString(stream.toByteArray())
            if (maxOf(bitmap.width, bitmap.height) <= 16) return null
            val smaller = bitmap.scale((bitmap.width * 3 / 4).coerceAtLeast(1),
                (bitmap.height * 3 / 4).coerceAtLeast(1))
            bitmap.recycle()
            bitmap = smaller
        }
    } finally {
        bitmap.recycle()
    }
}
