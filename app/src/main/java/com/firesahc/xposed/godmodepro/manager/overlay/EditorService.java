package com.firesahc.xposed.godmodepro.manager.overlay;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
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
import android.widget.Toast;

import com.firesahc.xposed.godmodepro.R;
import com.firesahc.xposed.godmodepro.manager.control.ControlClient;

import java.lang.ref.WeakReference;
import java.util.Objects;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Lives only while editing. The foreground notification is independent of the rule store. */
public final class EditorService extends Service implements EditorWindow.Events {
    private static final long POLL_MS = 1_000;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private ControlClient client; // serial worker only
    private EditorWindow window;
    private String target;
    private boolean choosing;
    private boolean manual;
    private final EditorCommands commands = new EditorCommands();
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

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int id) {
        if (intent == null || stopAction.equals(intent.getAction())) {
            finish(0);
        } else if (!EditorSettings.access(this).accepts(intent.getAction(),
                intent.getLongExtra(EditorEntries.GENERATION, -1))) {
            // A delayed tap must neither start a service nor tear down a newer session.
            if (window == null || !EditorSettings.enabled(this)) finish(0);
        } else if (window == null && !ending) {
            generation = intent.getLongExtra(EditorEntries.GENERATION, -1);
            try {
                foreground();
                if (!Settings.canDrawOverlays(this)) throw new SecurityException();
                window = new EditorWindow(this);
                window.show();
                EditorEntries.setRunning(this, true);
                // The overlay becomes attached on the next window traversal.
                poll();
                main.postDelayed(pulse, POLL_MS);
            } catch (RuntimeException denied) {
                finish(R.string.access_error);
            }
        }
        return START_NOT_STICKY;
    }

    private void foreground() {
        NotificationManager notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel(EditorEntries.CHANNEL, getString(R.string.channel),
                NotificationManager.IMPORTANCE_LOW));
        var exit = PendingIntent.getService(this, 1, new Intent(this, EditorService.class).setAction(stopAction),
                PendingIntent.FLAG_ONE_SHOT | PendingIntent.FLAG_IMMUTABLE);
        Notification notice = new Notification.Builder(this, EditorEntries.CHANNEL)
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

    private final Runnable pulse = new Runnable() {
        @Override public void run() {
            if (ending) return;
            long now = SystemClock.elapsedRealtime();
            if (!EditorSettings.access(EditorService.this).current(generation)) {
                finish(0);
                return;
            }
            if (!Settings.canDrawOverlays(EditorService.this)
                    || !getSystemService(PowerManager.class).isInteractive()
                    || (picking == null && !window.visible()) || commands.stalled(now)) {
                finish(R.string.safety_stop);
                return;
            }
            if (!commands.busy() && picking == null) poll();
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
        if (!EditorCommands.isSeek(action)) window.busy();
        enqueue(action);
    }

    @Override public long session() { return commands.session(); }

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
        if (!EditorSettings.access(this).current(generation) || !Settings.canDrawOverlays(this)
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
            boolean restored = window.picked(request, target, reply.state);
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
        if (commands.busy()) commands.offer(action);
        else dispatch(action);
    }

    private record Reply(String id, Bundle state, List<String> options) {}

    private boolean current(EditorCommands.Flight work) {
        return !ending && commands.current(work, EditorSettings.access(this));
    }

    // All client and binder access stays on the serial worker. Never replay a gesture
    // against a replacement process, even when its package and PID are identical.
    private Reply request(EditorCommands.Flight work) throws Exception {
        String action = work.action();
        String id = work.target();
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
            if (!current(work)) return null;
            if (candidate == null) return new Reply(null, null, null);
            id = candidate;
            state = client.follow(id, () -> current(work));
        } else if (action.startsWith("resumePick:")) {
            // The picker can return a result before the original Activity resumes. Only poll
            // eligibility here. Never replay an edit, and never follow a different application.
            long until = SystemClock.elapsedRealtime() + 3000;
            while (true) {
                if (!current(work)) return null;
                if (SystemClock.elapsedRealtime() >= until) throw new IllegalStateException();
                String foreground = client.foreground();
                if (!current(work)) return null;
                boolean visible = work.manual() && client.visibleTargets().contains(id);
                long remaining = until - SystemClock.elapsedRealtime();
                if (remaining <= 0) throw new IllegalStateException();
                if (work.canResumePick(foreground, visible)) break;
                if (foreground != null) throw new IllegalStateException();
                Thread.sleep(Math.min(100, remaining));
            }
            if (!current(work)) return null;
            state = client.resumePick(id, work.manual(), action, () -> current(work));
        } else if ("select".equals(action)) state = client.select(id, () -> current(work));
        else state = client.command(action, message -> commands.received(work.session(), message),
                () -> current(work));
        return new Reply(id, state, null);
    }

    private void dispatch(String action) {
        var work = commands.begin(action, target, manual, generation, SystemClock.elapsedRealtime());
        job = io.submit(() -> {
            Reply result = null;
            try {
                if (current(work)) result = request(work);
            } catch (Exception disconnected) {
                if (client != null) client.close();
                client = null;
            }
            Reply reply = result;
            main.post(() -> complete(work, reply));
        });
    }

    private void complete(EditorCommands.Flight work, Reply reply) {
        if (ending || !commands.retire(work)) return;
        job = null;
        if (!EditorSettings.access(this).current(work.generation())) {
            finish(0);
            return;
        }
        String action = work.action();
        long session = work.session();
        if (session == commands.session()) {
            if (action.startsWith("resumePick:")) {
                returned(reply);
                return;
            }
            if (reply == null) {
                showReceipt(commands.invalidate());
                target = null;
                manual = false;
                // A failed manual acquisition must not silently switch to automatic follow.
                choosing = choosing || "select".equals(action);
                if ("select".equals(action)) window.selectionFailed();
                else window.noConnection();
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
                        || (!window.draggingSlider() && (!window.editing() || !window.sameInput(target, reply.state))))) {
                    if (action.startsWith("op:pick:")) {
                        String ticket = reply.state.getString("pickTicket");
                        if (ticket != null) {
                            launchPicker(ticket);
                            return;
                        }
                        Toast.makeText(this, R.string.op_target_lost, Toast.LENGTH_SHORT).show();
                    } else if (action.startsWith("op:")) window.operationReply(reply.state);
                    window.render(target, reply.state);
                    // A folded toolbar has no feedback surface. Leave its receipt for the toast below.
                    if (!window.collapsed()) commands.takeReceipt();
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
        main.removeCallbacksAndMessages(null);
        // Interrupt outstanding IPC waits, then release the grant on the same serial worker.
        if (job != null) job.cancel(true);
        io.execute(() -> { if (client != null) client.close(); });
        io.shutdown();
        if (window != null) window.close();
        stopForeground(STOP_FOREGROUND_REMOVE);
        EditorEntries.setRunning(this, false);
        super.onDestroy();
    }
}
