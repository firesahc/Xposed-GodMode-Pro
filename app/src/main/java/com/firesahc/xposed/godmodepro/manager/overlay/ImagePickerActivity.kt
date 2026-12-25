package com.firesahc.xposed.godmodepro.manager.overlay

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Bundle
import android.os.ResultReceiver
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ProgressBar
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.IntentCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import com.firesahc.xposed.godmodepro.manager.importIcon
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

/** One separate task per request. The overlay decides whether the returned field is still relevant. */
class ImagePickerActivity : ComponentActivity() {
    companion object {
        private const val RECEIVER = "receiver"
        private const val IMPORTING = "importing"

        @JvmStatic
        fun launch(context: Context, receiver: ResultReceiver) {
            val request = Intent(context, ImagePickerActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
                .putExtra(RECEIVER, receiver)
            try {
                context.startActivity(request)
            } catch (_: RuntimeException) {
                receiver.send(Activity.RESULT_FIRST_USER, null)
            }
        }
    }

    // Retain only the bounded import job across rotation, never an Activity or the editor.
    class Import : ViewModel() {
        var task: Deferred<String?>? = null
            private set

        fun start(context: Context, uri: Uri) {
            if (task == null) task = viewModelScope.async(Dispatchers.IO) {
                try {
                    require(uri.scheme == "content")
                    importIcon(ImageDecoder.createSource(context.contentResolver, uri))
                } catch (_: Exception) { null }
            }
        }
    }

    private val model by viewModels<Import>()
    private var receiver: ResultReceiver? = null
    private val picker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) complete(RESULT_CANCELED)
        else {
            model.start(applicationContext, uri)
            awaitImport()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        receiver = IntentCompat.getParcelableExtra(intent, RECEIVER, ResultReceiver::class.java)
        when {
            receiver == null -> finishAndRemoveTask()
            model.task != null -> awaitImport()
            savedInstanceState == null -> try {
                picker.launch("image/*")
            } catch (_: RuntimeException) {
                complete(RESULT_FIRST_USER)
            }
            savedInstanceState.getBoolean(IMPORTING) -> complete(RESULT_CANCELED)
            // Otherwise the restored activity result registry is still waiting for GetContent.
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(IMPORTING, model.task != null)
        super.onSaveInstanceState(outState)
    }

    private fun awaitImport() {
        setContentView(ProgressBar(this), FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))
        lifecycleScope.launch {
            val image = model.task?.await()
            if (image == null) complete(RESULT_FIRST_USER)
            else complete(RESULT_OK, Bundle().apply { putString("image", image) })
        }
    }

    private fun complete(code: Int, data: Bundle? = null) {
        val callback = receiver ?: return
        receiver = null
        finishAndRemoveTask()
        callback.send(code, data)
    }

    override fun onDestroy() {
        if (isFinishing) receiver?.send(RESULT_CANCELED, null)
        receiver = null
        super.onDestroy()
    }
}
