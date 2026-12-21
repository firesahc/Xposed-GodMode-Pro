package com.firesahc.xposed.godmodepro.manager;

import android.app.Activity;
import android.content.Intent;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.Toast;

import com.firesahc.xposed.godmodepro.R;
import com.firesahc.xposed.godmodepro.databinding.ActivityMainBinding;

public final class MainActivity extends Activity {
    private ActivityMainBinding ui;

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
        ui.overlay.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
            } catch (RuntimeException unavailable) {
                Toast.makeText(this, R.string.settings_unavailable, Toast.LENGTH_LONG).show();
            }
        });
    }

    @Override protected void onResume() {
        super.onResume();
        ui.overlay.setText(Settings.canDrawOverlays(this)
                ? R.string.permission_granted : R.string.permission_grant);
    }
}
