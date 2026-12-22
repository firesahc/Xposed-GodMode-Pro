package com.firesahc.xposed.godmodepro.manager.overlay;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.service.quicksettings.TileService;
import android.widget.Toast;

import com.firesahc.xposed.godmodepro.R;
import com.firesahc.xposed.godmodepro.ipc.ControlClient;
import com.firesahc.xposed.godmodepro.manager.MainActivity;
import com.firesahc.xposed.godmodepro.manager.tile.EditorTileService;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Lives only while editing. The foreground notification is independent of the rule store. */
public final class EditorService extends Service {
    private static final String CHANNEL = "editor";
    private static final String STOP = "stop";
    private static final long POLL_MS = 1_000;
    private static final long STALL_MS = 6_000;
    private static final long PICK_TIMEOUT_MS = 30_000;
    private static volatile boolean running;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private ControlClient client; // serial worker only
    private EditorWindow window;
    private String target;
    private int revision;
    private long pendingSince;
    private long lastTouch;
    private boolean ending;

    public static boolean active() { return running; }

    public static boolean toggle(Context context) {
        Intent service = new Intent(context, EditorService.class);
        try {
            if (active()) return context.stopService(service);
            if (!Settings.canDrawOverlays(context)) return false;
            return context.startForegroundService(service) != null;
        } catch (RuntimeException restricted) {
            return false;
        }
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int id) {
        if (intent == null || STOP.equals(intent.getAction())) {
            finish(0);
        } else if (window == null && !ending) {
            try {
                foreground();
                if (!Settings.canDrawOverlays(this)) throw new SecurityException();
                window = new EditorWindow(this);
                window.show();
                running = true;
                refreshTile();
                lastTouch = SystemClock.elapsedRealtime();
                updateShortcut(this);
                // The overlay becomes attached on the next window traversal.
                query("targets");
                main.postDelayed(pulse, POLL_MS);
            } catch (RuntimeException denied) {
                finish(R.string.access_error);
            }
        }
        return START_NOT_STICKY;
    }

    public static boolean shortcutEnabled(Context context) {
        return context.getSharedPreferences(CHANNEL, MODE_PRIVATE).getBoolean("shortcut", false);
    }

    public static void shortcut(Context context, boolean enabled) {
        context.getSharedPreferences(CHANNEL, MODE_PRIVATE).edit().putBoolean("shortcut", enabled).apply();
        updateShortcut(context);
    }

    private static void updateShortcut(Context context) {
        var notifications = context.getSystemService(NotificationManager.class);
        if (running || !shortcutEnabled(context)) {
            notifications.cancel(2);
            return;
        }
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) return;
        notifications.createNotificationChannel(new NotificationChannel(CHANNEL, context.getString(R.string.channel),
                NotificationManager.IMPORTANCE_LOW));
        var start = PendingIntent.getForegroundService(context, 2, new Intent(context, EditorService.class),
                PendingIntent.FLAG_IMMUTABLE);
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

    private void foreground() {
        NotificationManager notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel(CHANNEL, getString(R.string.channel),
                NotificationManager.IMPORTANCE_LOW));
        var open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE);
        var exit = PendingIntent.getService(this, 1, new Intent(this, EditorService.class).setAction(STOP),
                PendingIntent.FLAG_IMMUTABLE);
        Notification notice = new Notification.Builder(this, CHANNEL)
                .setOngoing(true).setSmallIcon(R.drawable.ic_editor)
                .setContentTitle(getString(R.string.ongoing))
                .setContentText(getString(R.string.return_to_manager)).setContentIntent(open)
                .addAction(new Notification.Action.Builder(null, getString(R.string.stop_editor), exit).build())
                .build();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, notice, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(1, notice);
        }
    }

    private void refreshTile() {
        try {
            TileService.requestListeningState(this, new ComponentName(this, EditorTileService.class));
        } catch (RuntimeException ignored) {
            // Some systems do not expose a tile until the user adds it.
        }
    }

    private final Runnable pulse = new Runnable() {
        @Override public void run() {
            if (ending) return;
            long now = SystemClock.elapsedRealtime();
            if (!Settings.canDrawOverlays(EditorService.this)
                    || !getSystemService(PowerManager.class).isInteractive()
                    || !window.visible() || (pendingSince != 0 && now - pendingSince > STALL_MS)) {
                finish(R.string.safety_stop);
                return;
            }
            if (window.intercepting() && now - lastTouch > PICK_TIMEOUT_MS) {
                finish(R.string.notice_too_long);
                return;
            }
            if (pendingSince == 0) query(target == null ? "targets" : "status");
            main.postDelayed(this, POLL_MS);
        }
    };

    void choose(String id) {
        target = id;
        runCommand(id == null ? "release" : "select");
    }

    void runCommand(String action) {
        if (ending) return;
        lastTouch = SystemClock.elapsedRealtime();
        window.busy();
        query(action);
    }

    // Invalidate poll results on every user interaction, including before a target switch.
    private void query(String action) {
        int ticket = ++revision;
        String id = target;
        pendingSince = SystemClock.elapsedRealtime();
        io.execute(() -> {
            try {
                if (client == null) client = new ControlClient(getApplicationContext());
                if ("release".equals(action)) client.release();
                if (id == null) {
                    List<String> options = client.targets();
                    main.post(() -> {
                        if (ticket != revision) return;
                        pendingSince = 0;
                        window.showTargets(options);
                    });
                } else {
                    Bundle result = "select".equals(action) ? client.select(id) : client.command(action);
                    if (result == null) throw new IllegalStateException("No target state");
                    main.post(() -> {
                        if (ticket != revision) return;
                        pendingSince = 0;
                        window.render(id, result);
                    });
                }
            } catch (Exception disconnected) {
                main.post(() -> {
                    if (ticket != revision) return;
                    pendingSince = 0;
                    if (id == null && "targets".equals(action)) window.noConnection();
                    else finish(R.string.safety_stop);
                });
            }
        });
    }

    void finish(int reason) {
        if (ending) return;
        ending = true;
        revision++;
        if (reason != 0) Toast.makeText(this, reason, Toast.LENGTH_SHORT).show();
        stopSelf();
    }

    @Override public void onDestroy() {
        ending = true;
        revision++;
        running = false;
        main.removeCallbacksAndMessages(null);
        if (window != null) window.close();
        io.execute(() -> { if (client != null) client.close(); });
        io.shutdown();
        stopForeground(STOP_FOREGROUND_REMOVE);
        updateShortcut(this);
        refreshTile();
        super.onDestroy();
    }
}
