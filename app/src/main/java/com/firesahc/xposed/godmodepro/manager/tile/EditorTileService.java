package com.firesahc.xposed.godmodepro.manager.tile;

import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

import com.firesahc.xposed.godmodepro.R;
import com.firesahc.xposed.godmodepro.manager.MainActivity;
import com.firesahc.xposed.godmodepro.manager.overlay.EditorService;

public final class EditorTileService extends TileService {
    @Override public void onStartListening() {
        super.onStartListening();
        update();
    }

    private void update() {
        Tile tile = getQsTile();
        if (tile == null) return;
        tile.setLabel(getString(R.string.tile_label));
        tile.setState(EditorService.active() ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.updateTile();
    }

    @Override public void onClick() {
        super.onClick();
        if (isLocked()) unlockAndRun(this::toggle);
        else toggle();
    }

    @SuppressWarnings("deprecation")
    private void toggle() {
        if (EditorService.toggle(this)) {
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
