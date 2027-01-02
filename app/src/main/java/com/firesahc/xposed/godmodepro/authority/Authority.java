package com.firesahc.xposed.godmodepro.authority;

import android.app.ActivityManager;
import android.app.ActivityManager.RunningAppProcessInfo;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Process;
import android.os.RemoteException;
import com.firesahc.xposed.godmodepro.ipc.CommitReceipt;
import com.firesahc.xposed.godmodepro.ipc.CommitReceipt.Reason;
import com.firesahc.xposed.godmodepro.ipc.Discovery;
import com.firesahc.xposed.godmodepro.ipc.IAuthority;
import com.firesahc.xposed.godmodepro.ipc.IResult;
import com.firesahc.xposed.godmodepro.ipc.ITarget;
import com.firesahc.xposed.godmodepro.ipc.ILogIngress;
import com.firesahc.xposed.godmodepro.ipc.ILogPolicy;
import com.firesahc.xposed.godmodepro.rule.ActiveRules;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticCodes;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticLevel;
import com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticRole;
import com.firesahc.xposed.godmodepro.diagnostics.core.DiagnosticRuntime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** Short synchronized registry operations. Disk and service binding run on one worker. */
public final class Authority extends IAuthority.Stub {
    private record Target(String key, String app, int uid, int pid, ITarget remote) {}
    private record Grant(Target target, IBinder token, IBinder.DeathRecipient death, EditHistory history, boolean automatic) {}
    private record Snapshot(long version, List<String> rules) {}

    private final Context context;
    private final StoreConnection storage;
    private final DiagnosticRelay diagnostics;
    private final Map<String, Target> targets = new HashMap<>();
    private final SnapshotLoads<Snapshot> snapshots = new SnapshotLoads<>();
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(
            r -> new Thread(r, "GodModePro-storage"));
    private final ForegroundTargets foreground = new ForegroundTargets();
    private final GrantSlot<Grant> grants = new GrantSlot<>();
    private long revision;
    private long epoch;

    public Authority(Context context) {
        this.context = context;
        storage = new StoreConnection(context);
        diagnostics = new DiagnosticRelay(context);
        diagnostics.refresh();
    }

    @Override public synchronized ILogIngress openDiagnostics(String app, ITarget remote, int schema, ILogPolicy observer) {
        String key = app + ":" + Binder.getCallingPid();
        Target target = targets.get(key);
        if (schema != 1 || target == null || target.uid != Binder.getCallingUid() || remote == null
                || target.remote.asBinder() != remote.asBinder()) return null;
        return diagnostics.open(key, app, target.uid, target.pid, observer);
    }

    @Override public void refreshDiagnostics() {
        requireOwner(Discovery.APP);
        diagnostics.refresh();
    }

    private static void record(DiagnosticCodes.Code code, String app, String request, long version) {
        DiagnosticRuntime.emit(code, code.minimumLevel(), DiagnosticRole.SYSTEM, app,
                b -> b.traceRef(request).revision(version < 0 ? null : version));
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
        Target target = new Target(key, app, Binder.getCallingUid(), Binder.getCallingPid(), remote);
        synchronized (this) {
            if (targets.containsKey(key)) throw new IllegalStateException("Already registered");
            remote.asBinder().linkToDeath(() -> disconnected(key, target), 0);
            targets.put(key, target);
            record(DiagnosticCodes.Code.TARGET_REGISTER, app, null, -1);
            Snapshot current = snapshots.get(app);
            if (current != null) send(target, current);
            else {
                var job = snapshots.initial(app);
                if (job != null) worker.execute(() -> load(job, 0));
            }
        }
    }

    private synchronized void disconnected(String key, Target target) {
        if (!targets.remove(key, target)) return;
        diagnostics.remove(key);
        record(DiagnosticCodes.Code.LINK_LOST, target.app, null, -1);
        foreground.report(key, false, false);
        Grant active = grants.current();
        if (active != null && active.target == target) revoke();
        if (targets.values().stream().noneMatch(t -> t.app.equals(target.app)))
            snapshots.remove(target.app);
    }

    private void load(SnapshotLoads.Load job, int attempt) {
        String app = job.app;
        synchronized (this) {
            if (!snapshots.current(job)) return;
        }
        var timing = new StoreConnection.Timing();
        Bundle data;
        try {
            data = storage.load(app, timing);
        } catch (Exception unavailable) {
            long duration = timing.phaseUs();
            synchronized (this) {
                if (!snapshots.current(job)) return;
                worker.schedule(() -> load(job, attempt + 1),
                        Math.min(60, 1L << Math.min(6, attempt)), TimeUnit.SECONDS);
            }
            if (attempt == 0) DiagnosticRuntime.emit(DiagnosticCodes.Code.STORAGE_FAILED,
                    DiagnosticLevel.ERROR, DiagnosticRole.SYSTEM, app,
                    b -> b.errorCode("STORAGE_NOT_READY").phase(timing.phase()).durationUs(duration));
            return;
        }
        long duration = timing.totalUs();
        long version;
        synchronized (this) {
            if (!snapshots.current(job)) return;
            publish(app, data, null);
            version = revision;
        }
        long count = data.getStringArrayList("rules").size();
        DiagnosticRuntime.emit(DiagnosticCodes.Code.SNAPSHOT_LOAD, DiagnosticLevel.INFO,
                DiagnosticRole.SYSTEM, app, b -> b.revision(version).count(count).durationUs(duration));
    }

    private static void send(Target target, Snapshot snapshot) {
        try { target.remote.snapshot(snapshot.version, snapshot.rules); }
        catch (RemoteException | RuntimeException dead) { DiagnosticRuntime.failure(DiagnosticCodes.Code.LINK_LOST,
                DiagnosticLevel.WARN, DiagnosticRole.SYSTEM, target.app, "TARGET_UNAVAILABLE", dead); }
    }

    private void publish(String app, Bundle data, String request) {
        List<String> rules = data.getStringArrayList("rules");
        if (rules == null) throw new IllegalStateException("Incomplete snapshot");
        Snapshot next = new Snapshot(++revision, rules);
        record(DiagnosticCodes.Code.SNAPSHOT_PUBLISHED, app, request, next.version);
        for (Target target : targets.values()) {
            if (!app.equals(target.app)) continue;
            snapshots.publish(app, next);
            send(target, next);
        }
    }

    @Override public List<String> targets() {
        requireOwner(Discovery.APP);
        synchronized (this) { return new ArrayList<>(targets.keySet()); }
    }

    /** Never enter ActivityManager while holding the registry lock or as the controller UID. */
    private Map<Integer, RunningAppProcessInfo> processes() {
        long identity = Binder.clearCallingIdentity();
        try {
            var running = context.getSystemService(ActivityManager.class).getRunningAppProcesses();
            Map<Integer, RunningAppProcessInfo> result = new HashMap<>();
            if (running != null) for (var process : running) result.put(process.pid, process);
            return result;
        } catch (RuntimeException unavailable) {
            return Map.of();
        } finally {
            Binder.restoreCallingIdentity(identity);
        }
    }

    private static boolean eligible(Target target, Map<Integer, RunningAppProcessInfo> running, boolean automatic) {
        if (target == null) return false;
        RunningAppProcessInfo info = running.get(target.pid);
        return info != null && info.uid == target.uid && ForegroundTargets.eligible(info.importance, automatic);
    }

    @Override public List<String> visibleTargets() {
        requireOwner(Discovery.APP);
        var running = processes();
        synchronized (this) {
            List<String> options = foreground.options();
            options.removeIf(key -> !eligible(targets.get(key), running, false));
            return options;
        }
    }

    @Override public synchronized void reportFocus(String app, ITarget remote, boolean visible, boolean focused) {
        String key = app + ":" + Binder.getCallingPid();
        Target sender = targets.get(key);
        if (sender == null || sender.uid != Binder.getCallingUid() || remote == null
                || sender.remote.asBinder() != remote.asBinder()) throw new SecurityException();
        foreground.report(key, visible, focused);
        // A focusable input overlay can take focus while the same activity remains resumed.
        // Keep its draft but block all writes until focus returns. Never carry it to another app.
        Grant active = grants.current();
        if (active != null && (active.target == sender ? !visible : active.automatic && visible && focused))
            revoke();
    }

    @Override public String foreground() {
        requireOwner(Discovery.APP);
        var running = processes();
        synchronized (this) {
            String key = foreground.candidate();
            return eligible(targets.get(key), running, true) ? key : null;
        }
    }

    @Override public long grantRevision() {
        requireOwner(Discovery.APP);
        synchronized (this) { return grants.revision(); }
    }

    @Override public ITarget follow(String key, IBinder token, long expected, IBinder original) throws RemoteException {
        return grant(key, token, true, expected, original);
    }

    @Override public ITarget select(String key, IBinder token, long expected, IBinder original) throws RemoteException {
        return grant(key, token, false, expected, original);
    }

    private ITarget grant(String key, IBinder token, boolean automatic, long expected, IBinder original)
            throws RemoteException {
        requireOwner(Discovery.APP);
        int uid = Binder.getCallingUid();
        Target selected;
        synchronized (this) {
            grants.require(expected);
            selected = targets.get(key);
            if (selected == null || token == null || original != null && selected.remote.asBinder() != original)
                throw new IllegalStateException("Target exited or replaced");
        }
        var running = processes();
        synchronized (this) {
            grants.require(expected);
            if (targets.get(key) != selected || !eligible(selected, running, automatic) || !foreground.visible(key)
                    || automatic && !foreground.accepts(key)) throw new IllegalStateException("Foreground target changed");
            IBinder.DeathRecipient death = () -> lost(token);
            token.linkToDeath(death, 0);
            Grant next = new Grant(selected, token, death, new EditHistory(), automatic);
            retire(grants.replace(expected, next));
            record(DiagnosticCodes.Code.GRANT_OPEN, selected.app, null, -1);
            try {
                if (automatic) selected.remote.authorizeForeground(token, uid);
                else selected.remote.authorize(token, uid);
                return selected.remote;
            } catch (RemoteException | RuntimeException error) {
                revoke();
                throw error;
            }
        }
    }

    @Override public synchronized void expireGrant(IBinder token) {
        Grant active = grants.current();
        if (active != null && active.target.uid == Binder.getCallingUid()
                && active.target.pid == Binder.getCallingPid()) lost(token);
    }

    @Override public void release(IBinder token) {
        requireOwner(Discovery.APP);
        lost(token);
    }

    private synchronized void lost(IBinder token) {
        Grant active = grants.current();
        if (active != null && active.token == token) revoke();
    }

    private void revoke() {
        retire(grants.clear());
    }

    private void retire(Grant old) {
        if (old == null) return;
        record(DiagnosticCodes.Code.GRANT_REVOKE, old.target.app, null, -1);
        try { old.token.unlinkToDeath(old.death, 0); } catch (RuntimeException ignored) { }
        try { old.target.remote.authorize(null, -1); } catch (RemoteException | RuntimeException ignored) { }
    }

    public synchronized void invalidate() {
        diagnostics.refresh();
        epoch++;
        revoke();
        snapshots.clear();
        Snapshot empty = new Snapshot(++revision, List.of());
        for (Target target : targets.values()) send(target, empty);
    }

    @Override public void refreshRules(String app, String ruleId) {
        requireOwner(Discovery.APP);
        if (app == null || ruleId == null) throw new IllegalArgumentException();
        queueRefresh(app, Set.of(ruleId));
    }

    @Override public boolean refreshRuleBatch(String app, String[] changedRuleIds) {
        requireOwner(Discovery.APP);
        if (app == null || app.isEmpty() || app.length() > 255
                || changedRuleIds == null || changedRuleIds.length == 0)
            throw new IllegalArgumentException();
        Set<String> ids = new HashSet<>();
        for (String id : changedRuleIds) {
            if (id == null || id.length() != 36 || !UUID.fromString(id).toString().equals(id))
                throw new IllegalArgumentException();
            ids.add(id);
        }
        queueRefresh(app, ids);
        return true;
    }

    private void queueRefresh(String app, Set<String> changedRuleIds) {
        // Queue behind editor commits so an older response cannot replace this reload.
        long expected;
        synchronized (this) { expected = epoch; }
        worker.execute(() -> {
            SnapshotLoads.Load job;
            synchronized (this) {
                if (expected != epoch || targets.values().stream().noneMatch(t -> t.app.equals(app))) return;
                Grant active = grants.current();
                if (active != null && active.target.app.equals(app)) active.history.forget(changedRuleIds);
                // Keep the last validated snapshot until storage confirms its replacement.
                job = snapshots.refresh(app);
            }
            load(job, 0);
        });
    }

    private boolean ownsGrant(Grant grant) {
        return grant != null && grant == grants.current() && grant.token.isBinderAlive()
                && targets.get(grant.target.key) == grant.target;
    }

    private boolean current(Grant grant) {
        return ownsGrant(grant)
                && (grant.automatic ? foreground.accepts(grant.target.key) : foreground.visible(grant.target.key));
    }

    @Override public void change(IBinder token, String request, String rule, IResult result) {
        requireOwner(Discovery.APP);
        if (request == null || result == null || !UUID.fromString(request).toString().equals(request))
            throw new IllegalArgumentException();
        synchronized (this) {
            Grant grant = grants.current();
            if (!current(grant) || token != grant.token) throw new SecurityException();
            if (rule != null && !grant.target.app.equals(ActiveRules.decode(rule).packageName()))
                throw new SecurityException();
            worker.execute(() -> commit(grant, request, rule, result));
        }
    }

    private void write(Grant grant, long expected, EditHistory.Attempt attempt) throws Exception {
        String app = grant.target.app;
        Runnable admit = () -> {
            boolean eligible = eligible(grant.target, processes(), grant.automatic);
            synchronized (this) {
                // Logical acceptance after binding. Never hold the monitor across storage IPC.
                attempt.admit(eligible && epoch == expected && current(grant));
            }
        };
        try {
            Bundle output;
            try {
                output = storage.write(app, attempt.change, admit);
            } catch (RemoteException lostReply) {
                output = storage.write(app, attempt.change, admit);
            }
            synchronized (this) {
                if (expected != epoch) throw new SecurityException();
                publish(app, output, attempt.change.request());
                // A focus change blocks new sends but does not revoke this receipt.
                attempt.confirm(ownsGrant(grant), output.getString("affected"));
            }
        } catch (StoreConnection.Rejected rejected) {
            attempt.reject();
            throw rejected;
        } finally {
            if (attempt.uncertain()) {
                attempt.abandon();
                synchronized (this) {
                    if (epoch == expected && targets.values().stream().anyMatch(t -> t.app.equals(app))) {
                        var job = snapshots.refresh(app);
                        worker.execute(() -> load(job, 0));
                    }
                }
            }
        }
    }

    private void commit(Grant grant, String request, String rule, IResult result) {
        Reason reason;
        EditHistory history = grant.history;
        EditHistory.Attempt attempt = null;
        try {
            String app = grant.target.app;
            record(DiagnosticCodes.Code.COMMIT_BEGIN, app, request, -1);
            var mutation = history.prepare(request, rule);
            if (!eligible(grant.target, processes(), grant.automatic)) throw new SecurityException();
            long expected;
            synchronized (this) {
                if (!current(grant)) throw new SecurityException();
                expected = epoch;
            }
            if (!history.committed(request)) {
                attempt = history.new Attempt(mutation);
                write(grant, expected, attempt);
            }
            record(DiagnosticCodes.Code.COMMIT_CONFIRMED, app, request, -1);
            reason = Reason.APPLIED;
        } catch (Exception failure) {
            record(DiagnosticCodes.Code.COMMIT_UNCONFIRMED, grant.target.app, request, -1);
            reason = attempt != null && attempt.uncertain() ? Reason.UNCONFIRMED
                    : failure instanceof StoreConnection.Rejected ? Reason.CONFLICT
                    : rule == null && !history.canUndo() ? Reason.NO_UNDO : Reason.UNAVAILABLE;
        }
        CommitReceipt receipt;
        synchronized (this) {
            receipt = new CommitReceipt(reason, ownsGrant(grant) && history.canUndo());
        }
        try { result.complete(receipt.encode(request)); } catch (RemoteException | RuntimeException ignored) { }
    }
}
