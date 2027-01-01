package com.firesahc.xposed.godmodepro.manager

import android.content.Intent
import androidx.core.net.toUri
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Slider
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import com.firesahc.xposed.godmodepro.manager.overlay.EditorSettings
import com.firesahc.xposed.godmodepro.R
import com.firesahc.xposed.godmodepro.manager.control.ControlClient
import com.firesahc.xposed.godmodepro.storage.RuleManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
fun SettingsContent(
    activity: MainActivity,
    shortcut: Boolean,
    overlay: Boolean,
    notifications: Boolean,
    scroll: ScrollState,
    about: () -> Unit,
    logs: () -> Unit,
    importRules: () -> Unit,
    exportRules: () -> Unit
) {
    val online = produceState<Int?>(initialValue = null) {
        value = withContext(Dispatchers.IO) {
            try {
                ControlClient(activity.applicationContext).use { it.targets().size }
            } catch (_: Exception) { -1 }
        }
    }.value
    Column(Modifier.fillMaxWidth().verticalScroll(scroll).padding(bottom = 16.dp)) {
        Section(stringResource(R.string.status_label))
        when {
            online == null -> Preference(stringResource(R.string.checking_status), stringResource(R.string.checking_hint))
            online < 0 -> Preference(
                stringResource(R.string.disconnected),
                stringResource(R.string.disconnected_hint)
            )
            else -> Preference(
                stringResource(R.string.available),
                if (online == 0) stringResource(R.string.available_hint)
                else stringResource(R.string.targets_online, online)
            )
        }
        NavigationPreference(stringResource(R.string.diagnostic_logs), onClick = logs)
        GroupDivider()
        Section(stringResource(R.string.permission_title))
        NavigationPreference(
            stringResource(R.string.overlay_label),
            status = stringResource(if (overlay) R.string.permission_granted else R.string.permission_grant),
            onClick = activity::overlaySettings
        )
        NavigationPreference(
            stringResource(R.string.notification_label),
            status = stringResource(if (notifications) R.string.permission_granted else R.string.permission_grant),
            onClick = activity::notifications
        )
        Toggle(
            stringResource(R.string.shortcut),
            checked = shortcut,
            enabled = notifications || shortcut,
            summary = stringResource(R.string.shortcut_hint),
            onChange = activity::updateShortcut
        )
        GroupDivider()
        Section(stringResource(R.string.editor_appearance))
        ToolbarTransparency(activity)
        GroupDivider()
        Section(stringResource(R.string.app_rules))
        val savePreviews = remember { mutableStateOf(RuleManager.previewsEnabled(activity)) }
        Toggle(stringResource(R.string.save_previews), savePreviews.value,
            summary = stringResource(R.string.save_previews_summary)) {
            RuleManager.setPreviewsEnabled(activity, it)
            savePreviews.value = it
        }
        NavigationPreference(stringResource(R.string.transfer_import), onClick = importRules)
        NavigationPreference(stringResource(R.string.transfer_export), onClick = exportRules)
        GroupDivider()
        NavigationPreference(stringResource(R.string.about), onClick = about)
    }
}

@Composable
private fun ToolbarTransparency(activity: MainActivity) {
    val percent = remember(activity) { mutableIntStateOf(EditorSettings.toolbarTransparency(activity)) }
    val title = stringResource(R.string.toolbar_transparency)
    val value = stringResource(R.string.toolbar_percent, percent.intValue)
    Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f).padding(end = 8.dp))
            Text(value, color = MaterialTheme.colors.primary, style = MaterialTheme.typography.subtitle2)
        }
        Summary(stringResource(R.string.toolbar_transparency_hint))
    }
    Slider(
        value = percent.intValue.toFloat(),
        onValueChange = { raw ->
            val next = raw.roundToInt()
            if (next != percent.intValue) {
                percent.intValue = next
                EditorSettings.setToolbarTransparency(activity, next)
            }
        },
        valueRange = 0f..EditorSettings.MAX_TRANSPARENCY.toFloat(),
        steps = EditorSettings.MAX_TRANSPARENCY / 5 - 1,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).semantics {
            contentDescription = title
            stateDescription = value
        }
    )
}

@Composable
fun GuideContent() {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
        Section(stringResource(R.string.help_setup))
        Preference(stringResource(R.string.help_scope), stringResource(R.string.disconnected_hint))
        Preference(stringResource(R.string.help_start), stringResource(R.string.help_start_summary))
        GroupDivider()
        Section(stringResource(R.string.help_edit))
        Preference(stringResource(R.string.help_window), stringResource(R.string.help_window_summary))
        Preference(stringResource(R.string.help_element), stringResource(R.string.help_element_summary))
        Preference(stringResource(R.string.help_finish), stringResource(R.string.help_finish_summary))
        Preference(stringResource(R.string.help_album), stringResource(R.string.help_album_summary))
    }
}

@Composable
fun AboutContent() {
    val context = LocalContext.current
    val info = remember(context) {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(context.packageName, 0)
    }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
        Column(
            Modifier.fillMaxWidth().padding(vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Image(painterResource(R.mipmap.ic_god), null, Modifier.size(80.dp))
            Text(stringResource(R.string.app_name), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.h6)
            Summary(stringResource(R.string.help_version, info.versionName.orEmpty(), info.longVersionCode))
        }
        Preference(stringResource(R.string.help_module), stringResource(R.string.xposed_description))
        Section(stringResource(R.string.help_project))
        val project = "https://github.com/firesahc/Xposed-GodMode-Pro"
        ProjectLink(stringResource(R.string.help_source), project)
        ProjectLink(stringResource(R.string.help_original), "https://github.com/kaisar945/Xposed-GodMode")
        ProjectLink(stringResource(R.string.help_feedback), "$project/issues")
        Preference(stringResource(R.string.help_license), "GNU GPL v3")
    }
}

@Composable
private fun ProjectLink(title: String, url: String) {
    val context = LocalContext.current
    NavigationPreference(title, url) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
        } catch (_: android.content.ActivityNotFoundException) {
            Toast.makeText(context, R.string.help_no_browser, Toast.LENGTH_SHORT).show()
        }
    }
}
