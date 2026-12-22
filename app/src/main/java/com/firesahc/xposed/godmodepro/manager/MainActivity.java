package com.firesahc.xposed.godmodepro.manager;

import android.Manifest;
import android.app.Activity;
import android.app.NotificationManager;
import android.content.Intent;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.Toast;

import com.firesahc.xposed.godmodepro.R;
import com.firesahc.xposed.godmodepro.databinding.ActivityMainBinding;
import com.firesahc.xposed.godmodepro.ipc.ControlClient;
import com.firesahc.xposed.godmodepro.manager.overlay.EditorService;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private ActivityMainBinding ui;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private int generation;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        ui = ActivityMainBinding.inflate(getLayoutInflater());
        setContentView(ui.getRoot());
        getWindow().setDecorFitsSystemWindows(false);
        int light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        boolean night = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        getWindow().getInsetsController().setSystemBarsAppearance(night ? 0 : light, light);
        ui.getRoot().setOnApplyWindowInsetsListener((view, insets) -> {
            var safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            return insets;
        });
        ui.overlay.setOnClickListener(v -> overlaySettings());
        ui.notifications.setOnClickListener(v -> notifications());
        ui.shortcut.setOnClickListener(v -> EditorService.shortcut(this, ui.shortcut.isChecked()));
        ui.toggle.setOnClickListener(v -> {
            if (!EditorService.active() && !Settings.canDrawOverlays(this)) {
                overlaySettings();
            } else if (!EditorService.toggle(this)) {
                Toast.makeText(this, R.string.access_error, Toast.LENGTH_LONG).show();
            }
            main.postDelayed(this::refreshButtons, 300);
        });
    }

    private void overlaySettings() {
        settings(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
    }

    private void notifications() {
        if (Build.VERSION.SDK_INT >= 33 && !notificationsVisible()
                && (!getPreferences(MODE_PRIVATE).getBoolean("asked", false)
                || shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))) {
            getPreferences(MODE_PRIVATE).edit().putBoolean("asked", true).apply();
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
            return;
        }
        settings(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
    }

    private boolean notificationsVisible() {
        return getSystemService(NotificationManager.class).areNotificationsEnabled();
    }

    private void settings(Intent intent) {
        try {
            startActivity(intent);
        } catch (RuntimeException unavailable) {
            Toast.makeText(this, R.string.settings_unavailable, Toast.LENGTH_LONG).show();
        }
    }

    @Override protected void onResume() {
        super.onResume();
        refreshButtons();
        checkConnection(++generation);
    }

    private void refreshButtons() {
        ui.overlay.setText(Settings.canDrawOverlays(this)
                ? R.string.permission_granted : R.string.permission_grant);
        ui.notifications.setText(notificationsVisible()
                ? R.string.permission_granted : R.string.permission_grant);
        ui.shortcut.setEnabled(notificationsVisible());
        ui.shortcut.setChecked(notificationsVisible() && EditorService.shortcutEnabled(this));
        ui.toggle.setText(EditorService.active() ? R.string.stop_editor : R.string.start_editor);
    }

    private void checkConnection(int ticket) {
        if (generation != ticket) return;
        worker.execute(() -> {
            int count;
            try (var client = new ControlClient(getApplicationContext())) {
                count = client.targets().size();
            } catch (Exception unavailable) {
                count = -1;
            }
            int result = count;
            main.post(() -> {
                if (generation != ticket) return;
                refreshButtons();
                ui.status.setText(result < 0 ? R.string.disconnected : R.string.available);
                ui.status.setTextColor(getColor(result < 0 ? R.color.gold : R.color.mint));
                ui.hint.setText(result < 0 ? getString(R.string.disconnected_hint)
                        : result == 0 ? getString(R.string.available_hint)
                        : getString(R.string.targets_online, result));
                main.postDelayed(() -> checkConnection(ticket), 3000);
            });
        });
    }

    @Override protected void onPause() {
        generation++;
        main.removeCallbacksAndMessages(null);
        super.onPause();
    }

    @Override protected void onDestroy() {
        worker.shutdown();
        super.onDestroy();
    }
}
