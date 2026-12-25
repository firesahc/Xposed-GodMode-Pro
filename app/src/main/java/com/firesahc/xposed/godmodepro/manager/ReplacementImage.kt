package com.firesahc.xposed.godmodepro.manager

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.core.content.edit
import androidx.core.graphics.scale
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.firesahc.xposed.godmodepro.R
import java.io.ByteArrayOutputStream
import java.util.Base64
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Import before entering the target, so a system picker never takes over its editing grant.
@Composable
internal fun ReplacementImageSetting() {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("editor", Context.MODE_PRIVATE) }
    var image by remember { mutableStateOf(prefs.getString("replacement", null)) }
    var loading by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            loading = true
            val imported = withContext(Dispatchers.IO) {
                try { importIcon(context, uri) } catch (_: Exception) { null }
            }
            loading = false
            if (imported == null) Toast.makeText(context, R.string.op_import_error, Toast.LENGTH_SHORT).show()
            else {
                prefs.edit { putString("replacement", imported) }
                image = imported
            }
        }
    }
    Preference(stringResource(R.string.op_import), stringResource(R.string.op_import_hint)) {
        if (!loading) try { picker.launch("image/*") }
        catch (_: android.content.ActivityNotFoundException) {
            Toast.makeText(context, R.string.op_import_error, Toast.LENGTH_SHORT).show()
        }
    }
    image?.let {
        ReplacementThumbnail(it)
        TextButton(enabled = !loading, onClick = {
            prefs.edit { remove("replacement") }
            image = null
        }) { Text(stringResource(R.string.op_forget)) }
    }
}

@Composable
internal fun ReplacementThumbnail(encoded: String) {
    val bitmap = remember(encoded) {
        val bytes = Base64.getDecoder().decode(encoded)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
    }
    if (bitmap != null) Image(bitmap, stringResource(R.string.op_image),
        Modifier.padding(horizontal = 16.dp).size(56.dp))
}

private fun importIcon(context: Context, uri: Uri): String? {
    require(uri.scheme == "content")
    val source = ImageDecoder.createSource(context.contentResolver, uri)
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
