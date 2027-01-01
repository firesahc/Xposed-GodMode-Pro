package com.firesahc.xposed.godmodepro.manager

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import androidx.core.net.toUri
import androidx.core.content.edit
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.*
import com.firesahc.xposed.godmodepro.R
import com.firesahc.xposed.godmodepro.manager.overlay.EditorEntries
import com.firesahc.xposed.godmodepro.manager.overlay.EditorSettings

class MainActivity : ComponentActivity() {
    private val model by viewModels<ManagerModel>()
    var overlay by mutableStateOf(false)
        private set
    var notificationsAllowed by mutableStateOf(false)
        private set
    var shortcut by mutableStateOf(false)
        private set
    var editingEnabled by mutableStateOf(false)
        private set

    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        EditorEntries.refreshEntries(this)
        refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        refresh()
        setContent { ManagerScreen(this, model) }
    }

    override fun onResume() {
        super.onResume()
        refresh()
        EditorEntries.refreshEntries(this)
        model.reload()
    }

    private fun refresh() {
        overlay = Settings.canDrawOverlays(this)
        notificationsAllowed = getSystemService(NotificationManager::class.java).areNotificationsEnabled()
        shortcut = EditorSettings.shortcutEnabled(this)
        editingEnabled = EditorSettings.enabled(this)
    }

    fun updateEditorPermission(enabled: Boolean) {
        EditorEntries.setEnabled(this, enabled)
        refresh()
        if (enabled && !overlay) overlaySettings()
    }

    fun updateShortcut(enabled: Boolean) {
        EditorEntries.shortcut(this, enabled)
        refresh()
    }

    fun overlaySettings() = openSettings(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
        "package:$packageName".toUri()))

    fun notifications() {
        val prefs = getPreferences(MODE_PRIVATE)
        if (Build.VERSION.SDK_INT >= 33 && !notificationsAllowed &&
            (!prefs.getBoolean("asked", false) || shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))) {
            prefs.edit { putBoolean("asked", true) }
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            openSettings(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        }
    }

    private fun openSettings(intent: Intent) {
        try { startActivity(intent) }
        catch (_: RuntimeException) {
            Toast.makeText(this, R.string.settings_unavailable, Toast.LENGTH_LONG).show()
        }
    }
}
