package com.firesahc.xposed.godmodepro.manager.tile;

import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

import com.firesahc.xposed.godmodepro.R;
import com.firesahc.xposed.godmodepro.manager.MainActivity;
import com.firesahc.xposed.godmodepro.manager.overlay.EditorEntries;
import com.firesahc.xposed.godmodepro.manager.overlay.EditorSettings;

public final class EditorTileService extends TileService {
    @Override public void onTileAdded() {
        super.onTileAdded();
        requestListeningState(this, new ComponentName(this, EditorTileService.class));
    }

    @Override public void onStartListening() {
        super.onStartListening();
        update();
    }

    private void update() {
        Tile tile = getQsTile();
        if (tile == null) return;
        tile.setLabel(getString(R.string.app_name));
        int state = !EditorSettings.enabled(this) ? Tile.STATE_UNAVAILABLE
                : EditorEntries.active() ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE;
        tile.setIcon(Icon.createWithResource(this, state == Tile.STATE_ACTIVE
                ? R.drawable.ic_angel_normal : R.drawable.ic_angel_disable));
        tile.setState(state);
        tile.updateTile();
    }

    @Override public void onClick() {
        super.onClick();
        if (!EditorSettings.enabled(this)) {
            update();
            return;
        }
        long generation = EditorSettings.generation(this);
        if (isLocked()) unlockAndRun(() -> toggle(generation));
        else toggle(generation);
    }

    @SuppressWarnings("deprecation")
    private void toggle(long generation) {
        if (!EditorSettings.enabled(this) || generation != EditorSettings.generation(this)) {
            update();
            return;
        }
        if (EditorEntries.toggle(this, generation)) {
            update();
            return;
        }
        Intent open = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE));
        } else {
            // API 30–33 only. The PendingIntent overload was introduced in API 34.
            //noinspection StartActivityAndCollapseDeprecated
            startActivityAndCollapse(open);
        }
    }
}
