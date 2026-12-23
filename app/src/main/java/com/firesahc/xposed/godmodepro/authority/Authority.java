package com.firesahc.xposed.godmodepro.authority;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Process;
import android.os.RemoteException;
import android.util.Log;
import com.firesahc.xposed.godmodepro.ipc.Discovery;
import com.firesahc.xposed.godmodepro.ipc.IAuthority;
import com.firesahc.xposed.godmodepro.ipc.IResult;
import com.firesahc.xposed.godmodepro.ipc.ITarget;
import com.firesahc.xposed.godmodepro.rule.ActiveRules;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** Short synchronized registry operations. Disk and service binding run on one worker. */
public final class Authority extends IAuthority.Stub {
    private record Target(String app, ITarget remote) {}
    private record Grant(Target target, IBinder token, IBinder.DeathRecipient death, EditHistory history) {}
    private record Snapshot(long version, List<String> rules) {}

    private final Context context;
    private final StoreConnection storage;
    private final Map<String, Target> targets = new HashMap<>();
    private final Map<String, Snapshot> snapshots = new HashMap<>();
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(
            r -> new Thread(r, "GodModePro-storage"));
    private Grant active;
    private long revision;
    private long epoch;

    public Authority(Context context) {
        this.context = context;
        storage = new StoreConnection(context);
    }

    private void requireOwner(String app) {
        int uid = Binder.getCallingUid();
        if (app == null || app.isEmpty() || app.length() > 255 || !Process.isApplicationUid(uid))
            throw new SecurityException();
        long identity = Binder.clearCallingIdentity();
        try {
            // This initial deployment only serves the user of the system context.
            PackageManager pm = context.getPackageManager();
            if (pm.getPackageUid(app, 0) != uid) throw new SecurityException();
        } catch (PackageManager.NameNotFoundException invalid) {
            throw new SecurityException();
        } finally {
            Binder.restoreCallingIdentity(identity);
        }
    }

    @Override public void registerTarget(String app, ITarget remote) throws RemoteException {
        requireOwner(app);
        if (Discovery.APP.equals(app) || remote == null) throw new SecurityException();
        String key = app + ":" + Binder.getCallingPid();
        Target target = new Target(app, remote);
        synchronized (this) {
            if (targets.containsKey(key)) throw new IllegalStateException("Already registered");
            remote.asBinder().linkToDeath(() -> disconnected(key, target), 0);
            targets.put(key, target);
            Snapshot current = snapshots.get(app);
            if (current != null) send(target, current);
            else worker.execute(() -> load(app, 0, null));
        }
    }

    private synchronized void disconnected(String key, Target target) {
        if (!targets.remove(key, target)) return;
        if (active != null && active.target == target) revoke();
        if (targets.values().stream().noneMatch(t -> t.app.equals(target.app)))
            snapshots.remove(target.app);
    }

    private void load(String app, int attempt, Snapshot previous) {
        long expected;
        synchronized (this) {
            if (snapshots.get(app) != previous || targets.values().stream().noneMatch(t -> t.app.equals(app))) return;
            expected = epoch;
        }
        try {
            Bundle data = storage.request(app, null, null, null);
            synchronized (this) {
                if (epoch == expected) {
                    publish(app, data);
                    Log.i("GodModePro", "Loaded storage snapshot " + revision);
                }
            }
        } catch (Exception unavailable) {
            if (attempt == 0) Log.w("GodModePro", "Storage not ready", unavailable);
            worker.schedule(() -> load(app, attempt + 1, previous), Math.min(60, 1L << Math.min(6, attempt)), TimeUnit.SECONDS);
        }
    }

    private static void send(Target target, Snapshot snapshot) {
        try { target.remote.snapshot(snapshot.version, snapshot.rules); }
        catch (RemoteException | RuntimeException dead) { Log.w("GodModePro", "Target unavailable"); }
    }

    private void publish(String app, Bundle data) {
        List<String> rules = data.getStringArrayList("rules");
        if (rules == null) throw new IllegalStateException("Incomplete snapshot");
        Snapshot next = new Snapshot(++revision, rules);
        for (Target target : targets.values()) {
            if (!app.equals(target.app)) continue;
            snapshots.put(app, next);
            send(target, next);
        }
    }

    @Override public List<String> targets() {
        requireOwner(Discovery.APP);
        synchronized (this) { return new ArrayList<>(targets.keySet()); }
    }

    @Override public ITarget select(String key, IBinder token) throws RemoteException {
        requireOwner(Discovery.APP);
        int uid = Binder.getCallingUid();
        synchronized (this) {
            Target selected = targets.get(key);
            if (selected == null || token == null) throw new IllegalStateException("目标已退出");
            revoke();
            IBinder.DeathRecipient death = () -> lost(token);
            token.linkToDeath(death, 0);
            active = new Grant(selected, token, death, new EditHistory());
            try {
                selected.remote.authorize(token, uid);
                return selected.remote;
            } catch (RemoteException | RuntimeException error) {
                revoke();
                throw error;
            }
        }
    }

    @Override public void release(IBinder token) {
        requireOwner(Discovery.APP);
        lost(token);
    }

    private synchronized void lost(IBinder token) {
        if (active != null && active.token == token) revoke();
    }

    private void revoke() {
        Grant old = active;
        active = null;
        if (old == null) return;
        try { old.token.unlinkToDeath(old.death, 0); } catch (RuntimeException ignored) { }
        try { old.target.remote.authorize(null, -1); } catch (RemoteException | RuntimeException ignored) { }
    }

    public synchronized void invalidate() {
        epoch++;
        revoke();
        snapshots.clear();
        Snapshot empty = new Snapshot(++revision, List.of());
        for (Target target : targets.values()) send(target, empty);
    }

    @Override public void refreshRules(String app, String ruleId) {
        requireOwner(Discovery.APP);
        if (app == null || ruleId == null) throw new IllegalArgumentException();
        // Queue behind editor commits so an older response cannot replace this reload.
        worker.execute(() -> {
            Snapshot previous;
            synchronized (this) {
                if (active != null && active.target.app.equals(app)) active.history.forget(ruleId);
                // Keep the last validated snapshot until storage confirms its replacement.
                previous = snapshots.get(app);
            }
            load(app, 0, previous);
        });
    }

    @Override public void change(IBinder token, String request, String rule, IResult result) {
        requireOwner(Discovery.APP);
        if (request == null || result == null || !UUID.fromString(request).toString().equals(request))
            throw new IllegalArgumentException();
        synchronized (this) {
            Grant grant = active;
            if (grant == null || token != grant.token) throw new SecurityException();
            if (rule != null && !grant.target.app.equals(ActiveRules.decode(rule).packageName()))
                throw new SecurityException();
            worker.execute(() -> commit(grant, request, rule, result));
        }
    }

    private void commit(Grant grant, String request, String rule, IResult result) {
        Bundle reply = new Bundle();
        try {
            String app = grant.target.app;
            EditHistory history = grant.history;
            var mutation = history.prepare(request, rule);
            long expected;
            synchronized (this) {
                if (grant != active || !grant.token.isBinderAlive()) throw new SecurityException();
                expected = epoch;
            }
            if (!history.committed(request)) {
                Bundle output;
                try {
                    output = storage.request(app, request, rule, mutation.remove());
                } catch (RemoteException lostReply) {
                    synchronized (this) {
                        if (epoch != expected || grant != active) throw new SecurityException();
                    }
                    output = storage.request(app, request, rule, mutation.remove());
                }
                synchronized (this) {
                    if (expected != epoch) throw new SecurityException();
                    history.accept(mutation, output.getString("affected"));
                    publish(app, output);
                }
            }
            reply.putBoolean("canUndo", history.canUndo());
            reply.putString("message", rule == null ? "已撤销" : "规则已保存");
        } catch (Exception failure) {
            Log.w("GodModePro", "Commit not confirmed: " + request, failure);
            reply.putString("error", "未确认保存结果，请检查连接或规则是否重复");
        }
        try { result.complete(reply); } catch (RemoteException | RuntimeException ignored) { }
    }
}
