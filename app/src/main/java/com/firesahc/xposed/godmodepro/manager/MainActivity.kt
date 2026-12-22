package com.firesahc.xposed.godmodepro.manager

import android.Manifest
import android.app.NotificationManager
import android.app.StatusBarManager
import android.content.ComponentName
import android.graphics.drawable.Icon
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
import com.firesahc.xposed.godmodepro.manager.overlay.EditorService
import com.firesahc.xposed.godmodepro.manager.tile.EditorTileService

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
        EditorService.refreshEntries(this)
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
        EditorService.refreshEntries(this)
        model.reload()
    }

    private fun refresh() {
        overlay = Settings.canDrawOverlays(this)
        notificationsAllowed = getSystemService(NotificationManager::class.java).areNotificationsEnabled()
        shortcut = EditorService.shortcutEnabled(this)
        editingEnabled = EditorService.enabled(this)
    }

    fun updateEditorPermission(enabled: Boolean) {
        EditorService.setEnabled(this, enabled)
        refresh()
        if (enabled && !overlay) overlaySettings()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || Build.VERSION.SDK_INT < 33 || isFinishing || isDestroyed) return

        // SystemUI accepts requests only from a foreground app. Record before the
        // prompt takes focus so dismissals and later manual removals are respected.
        val prefs = getPreferences(MODE_PRIVATE)
        val key = "editor_tile_requested"
        if (prefs.getBoolean(key, false)) return
        val statusBar = getSystemService(StatusBarManager::class.java) ?: return
        prefs.edit { putBoolean(key, true) }
        try {
            statusBar.requestAddTileService(
                ComponentName(this, EditorTileService::class.java), getString(R.string.app_name),
                Icon.createWithResource(this, R.drawable.ic_editor), mainExecutor
            ) { result ->
                if (result == StatusBarManager.TILE_ADD_REQUEST_ERROR_APP_NOT_IN_FOREGROUND) {
                    // The system never showed the prompt. Retry on the next foreground visit.
                    prefs.edit { remove(key) }
                }
            }
        } catch (_: RuntimeException) {
            // Some ROMs do not implement the prompt. Manual addition remains available.
            Toast.makeText(this, R.string.tile_manual, Toast.LENGTH_LONG).show()
        }
    }

    fun updateShortcut(enabled: Boolean) {
        EditorService.shortcut(this, enabled)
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
