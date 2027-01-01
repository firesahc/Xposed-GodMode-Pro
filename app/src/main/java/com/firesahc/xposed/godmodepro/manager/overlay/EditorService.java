package com.firesahc.xposed.godmodepro.manager.overlay;

import android.Manifest;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.ResultReceiver;
import android.os.SystemClock;
import android.provider.Settings;
import android.service.quicksettings.TileService;
import android.widget.Toast;

import com.firesahc.xposed.godmodepro.R;
import com.firesahc.xposed.godmodepro.manager.control.ControlClient;
import com.firesahc.xposed.godmodepro.manager.MainActivity;
import com.firesahc.xposed.godmodepro.manager.tile.EditorTileService;

import java.lang.ref.WeakReference;
import java.util.Objects;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Lives only while editing. The foreground notification is independent of the rule store. */
public final class EditorService extends Service implements EditorWindow.Events {
    private static final String CHANNEL = "editor";
    private static final String GENERATION = "generation";
    private static final long POLL_MS = 1_000;
    private static final long STALL_MS = 6_000;
    private static volatile boolean running;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private ControlClient client; // serial worker only
    private EditorWindow window;
    private String target;
    private boolean choosing;
    private boolean manual;
    private final EditorCommands commands = new EditorCommands();
    private long pendingSince;
    private volatile boolean ending;
    private Future<?> job;
    private long generation;
    // Toolbar sessions can change without the master permission generation changing.
    private final String stopAction = "stop." + UUID.randomUUID();
    private EditorCommands.ImageRequest picking;
    private final Runnable pickTimeout = () -> finish(R.string.safety_stop);

    // The system can retain a receiver after the toolbar was closed.
    private static final class PickerResult extends ResultReceiver {
        private final WeakReference<EditorService> owner;
        private final String ticket;

        PickerResult(EditorService service, String ticket) {
            super(service.main);
            owner = new WeakReference<>(service);
            this.ticket = ticket;
        }

        @Override protected void onReceiveResult(int code, Bundle data) {
            EditorService service = owner.get();
            if (service != null) service.receiveImage(ticket, code, data);
        }
    }

    public static boolean active() { return running; }

    static final String TRANSPARENCY = "toolbar_transparency";
    public static final int MAX_TRANSPARENCY = 70;

    static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(CHANNEL, MODE_PRIVATE);
    }

    public static int toolbarTransparency(Context context) {
        return clampTransparency(preferences(context).getInt(TRANSPARENCY, 0));
    }

    public static void setToolbarTransparency(Context context, int percent) {
        preferences(context).edit().putInt(TRANSPARENCY, clampTransparency(percent)).apply();
    }

    private static int clampTransparency(int percent) {
        return Math.max(0, Math.min(MAX_TRANSPARENCY, percent));
    }

    static float toolbarAlpha(int percent) {
        return (100 - clampTransparency(percent)) / 100f;
    }

    private static EditorAccess access(Context context) {
        var prefs = preferences(context);
        return new EditorAccess(prefs.getBoolean("enabled", false), prefs.getBoolean("shortcut", false),
                prefs.getLong(GENERATION, 0));
    }

    public static boolean enabled(Context context) { return access(context).enabled(); }

    public static void setEnabled(Context context, boolean allowed) {
        EditorAccess next = access(context).withEnabled(allowed);
        preferences(context).edit().putBoolean("enabled", allowed)
                .putLong(GENERATION, next.generation()).apply();
        // Publish the gate before stopping: onDestroy must not recreate the shortcut.
        if (!allowed) context.stopService(new Intent(context, EditorService.class));
        refreshEntries(context);
    }

    public static void refreshEntries(Context context) {
        updateShortcut(context);
        refreshTile(context);
    }

    public static long generation(Context context) { return access(context).generation(); }

    private static Intent startIntent(Context context, String source, long generation) {
        return new Intent(context, EditorService.class).setAction(source).putExtra(GENERATION, generation);
    }

    public static boolean toggle(Context context, long generation) {
        if (!access(context).accepts(EditorAccess.TILE, generation)) return false;
        Intent service = startIntent(context, EditorAccess.TILE, generation);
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
        if (intent == null || stopAction.equals(intent.getAction())) {
            finish(0);
        } else if (!access(this).accepts(intent.getAction(), intent.getLongExtra(GENERATION, -1))) {
            // A delayed tap must neither start a service nor tear down a newer session.
            if (window == null || !enabled(this)) finish(0);
        } else if (window == null && !ending) {
            generation = intent.getLongExtra(GENERATION, -1);
            try {
                foreground();
                if (!Settings.canDrawOverlays(this)) throw new SecurityException();
                window = new EditorWindow(this);
                window.show();
                running = true;
                refreshTile(this);
                updateShortcut(this);
                // The overlay becomes attached on the next window traversal.
                poll();
                main.postDelayed(pulse, POLL_MS);
            } catch (RuntimeException denied) {
                finish(R.string.access_error);
            }
        }
        return START_NOT_STICKY;
    }

    public static boolean shortcutEnabled(Context context) {
        return access(context).shortcut();
    }

    public static void shortcut(Context context, boolean enabled) {
        preferences(context).edit().putBoolean("shortcut", enabled).apply();
        updateShortcut(context);
    }

    private static void updateShortcut(Context context) {
        var notifications = context.getSystemService(NotificationManager.class);
        EditorAccess state = access(context);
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

    private void foreground() {
        NotificationManager notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel(CHANNEL, getString(R.string.channel),
                NotificationManager.IMPORTANCE_LOW));
        var exit = PendingIntent.getService(this, 1, new Intent(this, EditorService.class).setAction(stopAction),
                PendingIntent.FLAG_ONE_SHOT | PendingIntent.FLAG_IMMUTABLE);
        Notification notice = new Notification.Builder(this, CHANNEL)
                .setOngoing(true).setSmallIcon(R.drawable.ic_editor)
                .setContentTitle(getString(R.string.ongoing))
                .setContentText(getString(R.string.close_toolbar_hint)).setContentIntent(exit)
                .addAction(new Notification.Action.Builder(null, getString(R.string.stop_editor), exit).build())
                .build();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, notice, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(1, notice);
        }
    }

    private static void refreshTile(Context context) {
        try {
            TileService.requestListeningState(context, new ComponentName(context, EditorTileService.class));
        } catch (RuntimeException ignored) {
            // Some systems do not expose a tile until the user adds it.
        }
    }

    private final Runnable pulse = new Runnable() {
        @Override public void run() {
            if (ending) return;
            long now = SystemClock.elapsedRealtime();
            if (!access(EditorService.this).current(generation)) {
                finish(0);
                return;
            }
            if (!Settings.canDrawOverlays(EditorService.this)
                    || !getSystemService(PowerManager.class).isInteractive()
                    || (picking == null && !window.visible()) || (pendingSince != 0 && now - pendingSince > STALL_MS)) {
                finish(R.string.safety_stop);
                return;
            }
            if (pendingSince == 0 && picking == null) poll();
            main.postDelayed(this, POLL_MS);
        }
    };

    private void poll() {
        // The overlay's own IME can temporarily take focus from the application.
        // Keep the grant alive, without replacing a draft or the user's slider position.
        dispatch(EditorCommands.heartbeat(choosing, manual, target != null, window.editing(), window.draggingSlider()));
    }

    @Override public void follow() { switchTo(null, false); }

    @Override public void choose(String id) { switchTo(id, id == null); }

    private void switchTo(String id, boolean list) {
        if (ending || picking != null) return;
        commands.invalidate();
        target = id;
        choosing = list;
        manual = id != null;
        window.busy();
        enqueue(list ? "targets" : manual ? "select" : "follow");
    }

    @Override public void runCommand(String action) {
        if (ending || picking != null || target == null || choosing) return;
        if (!action.startsWith("seek:")) window.busy();
        enqueue(action);
    }

    @Override public void pickImage(String selectionId) {
        if (selectionId != null) runCommand("op:pick:" + selectionId);
    }

    private void launchPicker(String ticket) {
        picking = new EditorCommands.ImageRequest(ticket, commands.session());
        main.postDelayed(pickTimeout, 180_000);
        // Launch from the visible overlay before hiding it. Keep the safety pulse running.
        ImagePickerActivity.launch(this, new PickerResult(this, ticket));
        window.picking(true);
    }

    private void receiveImage(String ticket, int code, Bundle data) {
        String image = code == Activity.RESULT_OK && data != null ? data.getString("image") : null;
        if (ending || picking == null || !picking.accept(ticket, commands.session(), image)) return;
        if (!access(this).current(generation) || !Settings.canDrawOverlays(this)
                || !getSystemService(PowerManager.class).isInteractive()) {
            finish(0);
            return;
        }
        if (image == null && code != Activity.RESULT_CANCELED)
            Toast.makeText(this, R.string.op_import_error, Toast.LENGTH_SHORT).show();
        dispatch("resumePick:" + ticket);
    }

    private void returned(Reply reply) {
        var request = picking;
        picking = null;
        main.removeCallbacks(pickTimeout);
        if (reply == null) {
            commands.invalidate();
            target = null;
            manual = choosing = false;
            window.noConnection();
        } else {
            boolean restored = request.ticket.equals(reply.state.getString("restoredPick"));
            window.picked(request.image(), !restored && reply.state.getBoolean("reselectPick"));
            window.render(target, reply.state);
            if (restored) {
                window.picking(false);
                return;
            }
        }
        window.picking(false);
        Toast.makeText(this, R.string.op_target_lost, Toast.LENGTH_SHORT).show();
    }

    private void enqueue(String action) {
        if (pendingSince != 0) commands.offer(action);
        else dispatch(action);
    }

    private record Reply(String id, Bundle state, List<String> options) {}

    // All client and binder access stays on the serial worker. Never replay a gesture
    // against a replacement process, even when its package and PID are identical.
    private Reply request(String action, String id, long session) throws Exception {
        if (client == null) client = new ControlClient(getApplicationContext());
        if ("targets".equals(action)) {
            client.release();
            return new Reply(null, null, client.visibleTargets());
        }
        if ("release".equals(action)) {
            client.release();
            return new Reply(null, null, null);
        }
        Bundle state;
        if ("follow".equals(action)) {
            String candidate = client.foreground();
            if (commands.session() != session) return null;
            if (candidate == null) return new Reply(null, null, null);
            id = candidate;
            state = client.follow(id);
        } else if (action.startsWith("resumePick:")) {
            // The picker can return a result before the original Activity resumes. Only poll
            // eligibility here. Never replay an edit, and never follow a different application.
            long until = SystemClock.elapsedRealtime() + 3000;
            while (true) {
                if (ending || commands.session() != session || !access(this).current(generation)) return null;
                String foreground = client.foreground();
                if (manual ? client.visibleTargets().contains(id) : id.equals(foreground)) break;
                if (foreground != null || SystemClock.elapsedRealtime() >= until) throw new IllegalStateException();
                Thread.sleep(100);
            }
            state = client.resumePick(id, manual, action);
        } else if ("select".equals(action)) state = client.select(id);
        else state = client.command(action, message -> commands.received(session, message),
                () -> !ending && commands.session() == session && access(this).current(generation));
        if (state == null || !state.containsKey("page"))
            throw new IllegalStateException("Unsupported editor protocol");
        return new Reply(id, state, null);
    }

    private void dispatch(String action) {
        long session = commands.session();
        String id = target;
        pendingSince = SystemClock.elapsedRealtime();
        job = io.submit(() -> {
            Reply result = null;
            try {
                if (!ending && commands.session() == session && access(this).current(generation))
                    result = request(action, id, session);
            } catch (Exception disconnected) {
                if (client != null) client.close();
                client = null;
            }
            Reply reply = result;
            main.post(() -> complete(session, action, reply));
        });
    }

    private void complete(long session, String action, Reply reply) {
        if (ending) return;
        pendingSince = 0;
        if (session == commands.session()) {
            if (action.startsWith("resumePick:")) {
                returned(reply);
                return;
            }
            if (reply == null) {
                showReceipt(commands.invalidate());
                target = null;
                manual = choosing = false;
                window.noConnection();
            } else if (reply.options != null) {
                window.showTargets(reply.options);
            } else if (reply.id == null && target != null && window.keepInputOnMissingTarget()) {
                // Input may have started while foreground() was already in flight.
                commands.offer("status");
            } else {
                boolean changed = !Objects.equals(reply.id, target);
                if (changed) {
                    commands.invalidate();
                    target = reply.id;
                    manual = false;
                    if (target == null) commands.offer("release");
                }
                boolean heartbeat = "status".equals(action) || "follow".equals(action);
                if (target == null) window.waiting();
                else if (!commands.hasBarrier() && (changed || !heartbeat
                        || (!window.draggingSlider() && !window.editing()))) {
                    if (action.startsWith("op:pick:")) {
                        String ticket = reply.state.getString("pickTicket");
                        if (ticket != null) {
                            launchPicker(ticket);
                            return;
                        }
                        Toast.makeText(this, R.string.op_target_lost, Toast.LENGTH_SHORT).show();
                    } else if (action.startsWith("op:")) window.operationReply(reply.state);
                    window.render(target, reply.state);
                    commands.takeReceipt(); // The normal page carries the message.
                }
            }
        }
        // A queued barrier can suppress the normal page.
        if (session == commands.session()) showReceipt(commands.takeReceipt());
        String next = commands.poll();
        if (next != null) dispatch(next);
    }

    private void showReceipt(String message) {
        if (message != null) Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    @Override public void finish(int reason) {
        if (ending) return;
        ending = true;
        String message = commands.invalidate();
        if (reason != 0) showReceipt(message);
        if (reason != 0) Toast.makeText(this, reason, Toast.LENGTH_SHORT).show();
        stopSelf();
    }

    @Override public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        if (ending || window == null || !window.needsNewTheme(config)) return;
        EditorWindow old = window;
        try {
            EditorWindow next = new EditorWindow(this);
            try {
                next.replace(old);
                window = next;
            } catch (RuntimeException failed) {
                next.close();
                throw failed;
            }
        } catch (RuntimeException lost) {
            finish(R.string.safety_stop);
        }
    }

    @Override public void onDestroy() {
        ending = true;
        commands.invalidate();
        picking = null;
        running = false;
        main.removeCallbacksAndMessages(null);
        // Interrupt outstanding IPC waits, then release the grant on the same serial worker.
        if (job != null) job.cancel(true);
        io.execute(() -> { if (client != null) client.close(); });
        io.shutdown();
        if (window != null) window.close();
        stopForeground(STOP_FOREGROUND_REMOVE);
        updateShortcut(this);
        refreshTile(this);
        super.onDestroy();
    }
}
