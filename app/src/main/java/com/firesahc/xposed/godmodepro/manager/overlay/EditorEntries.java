package com.firesahc.xposed.godmodepro.manager.overlay;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.provider.Settings;
import android.service.quicksettings.TileService;

import com.firesahc.xposed.godmodepro.R;
import com.firesahc.xposed.godmodepro.manager.MainActivity;
import com.firesahc.xposed.godmodepro.manager.tile.EditorTileService;

/** Publishes the editor's system entry points and validates delayed launch intents. */
public final class EditorEntries {
    private EditorEntries() {}

    static final String CHANNEL = "editor";
    static final String GENERATION = "generation";
    private static volatile boolean running;

    public static boolean active() { return running; }

    static void setRunning(Context context, boolean active) {
        running = active;
        refreshEntries(context);
    }

    public static void setEnabled(Context context, boolean allowed) {
        EditorSettings.setEnabled(context, allowed);
        // Publish the gate before stopping: onDestroy must not recreate the shortcut.
        if (!allowed) context.stopService(new Intent(context, EditorService.class));
        refreshEntries(context);
    }

    public static void refreshEntries(Context context) {
        updateShortcut(context);
        refreshTile(context);
    }

    private static Intent startIntent(Context context, String source, long generation) {
        return new Intent(context, EditorService.class).setAction(source).putExtra(GENERATION, generation);
    }

    public static boolean toggle(Context context, long generation) {
        if (!EditorSettings.access(context).accepts(EditorAccess.TILE, generation)) return false;
        Intent service = startIntent(context, EditorAccess.TILE, generation);
        try {
            if (active()) return context.stopService(service);
            if (!Settings.canDrawOverlays(context)) return false;
            return context.startForegroundService(service) != null;
        } catch (RuntimeException restricted) {
            return false;
        }
    }

    public static void shortcut(Context context, boolean enabled) {
        EditorSettings.setShortcut(context, enabled);
        updateShortcut(context);
    }

    private static void updateShortcut(Context context) {
        var notifications = context.getSystemService(NotificationManager.class);
        EditorAccess state = EditorSettings.access(context);
        if (!state.showShortcut(running, notifications.areNotificationsEnabled()) ||
                (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED)) {
            notifications.cancel(2);
            return;
        }
        notifications.createNotificationChannel(new NotificationChannel(CHANNEL, context.getString(R.string.channel),
                NotificationManager.IMPORTANCE_LOW));
        var start = PendingIntent.getForegroundService(context, 2,
                startIntent(context, EditorAccess.NOTIFICATION, state.generation()),
                PendingIntent.FLAG_CANCEL_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        var open = PendingIntent.getActivity(context, 0, new Intent(context, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE);
        var shortcut = new Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_editor)
                .setContentTitle(context.getString(R.string.app_name))
                .setContentText(context.getString(R.string.start_editor))
                .setContentIntent(Settings.canDrawOverlays(context) ? start : open)
                .setOnlyAlertOnce(true)
                .build();
        try {
            notifications.notify(2, shortcut);
        } catch (SecurityException revoked) {
            // An optional notification is never required to leave editing.
        }
    }

    private static void refreshTile(Context context) {
        try {
            TileService.requestListeningState(context, new ComponentName(context, EditorTileService.class));
        } catch (RuntimeException ignored) {
            // Some systems do not expose a tile until the user adds it.
        }
    }
}
