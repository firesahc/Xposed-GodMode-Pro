package com.firesahc.xposed.godmodepro.authority;

import android.content.*;
import android.os.Binder;
import android.os.IBinder;
import android.os.SystemClock;
import android.os.UserManager;
import com.firesahc.xposed.godmodepro.diagnostics.api.*;
import com.firesahc.xposed.godmodepro.diagnostics.core.*;
import com.firesahc.xposed.godmodepro.ipc.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import static com.firesahc.xposed.godmodepro.diagnostics.core.LogPolicy.*;

/** Owns only diagnostic state. Never calls out while holding a registration or queue lock. */
final class DiagnosticRelay extends RemoteEvents {
    private final Context context;
    private final String scope = UUID.randomUUID().toString();
    private final ConcurrentHashMap<String, Channel> channels = new ConcurrentHashMap<>();
    private final Map<Integer, Budget> budgets = new HashMap<>();
    private final AtomicBoolean refresh = new AtomicBoolean();
    private final Budget global = new Budget();
    private int bytes, records, retry;
    private ServiceConnection binding;
    private ILogIngress service;
    private long opened, lastUse, nextBind;
    private boolean canCheckpoint, dirty;
    private boolean canReportPolicy;
    private final AtomicBoolean receiptsChanged = new AtomicBoolean();

    DiagnosticRelay(Context context) {
        super(null, 256);
        this.context = context;
        DiagnosticRuntime.install(this);
    }

    void refresh() { refresh.set(true); wake(0); }

    synchronized ILogIngress open(String key, String app, int uid, int pid, ILogPolicy observer) {
        if (observer == null || channels.size() >= 64 && !channels.containsKey(key)) return null;
        remove(key);
        Channel channel = new Channel(app, uid, pid, observer);
        channels.put(key, channel);
        receiptsChanged.set(true);
        budgets.computeIfAbsent(uid, ignored -> new Budget());
        if (policy.generation() == 0) refresh();
        return channel;
    }

    synchronized void remove(String key) {
        Channel old = channels.remove(key);
        if (old == null) return;
        old.valid = false;
        receiptsChanged.set(true);
        Budget budget = budgets.get(old.uid);
        bytes -= old.pendingBytes;
        records -= old.pendingCount;
        budget.queued -= old.pendingBytes;
        lost(Loss.STALE, old.pendingCount);
        old.pending.clear();
        if (channels.values().stream().noneMatch(c -> c.uid == old.uid)) budgets.remove(old.uid);
    }

    private static final class Budget {
        int queued, calls, volume;
        long second;
        boolean reserve(int size, int limit, int count) {
            long now = SystemClock.elapsedRealtime() / 1000;
            if (now != second) { second = now; calls = volume = 0; }
            if (++calls > count || volume + size > limit) return false;
            volume += size;
            return true;
        }
    }

    private record Batch(long generation, long version, byte[] data, int size, long time, long retryAt) {}

    private final class Channel extends ILogIngress.Stub {
        final String app, source = UUID.randomUUID().toString();
        final int uid, pid;
        final ILogPolicy observer;
        final ArrayDeque<Batch> pending = new ArrayDeque<>();
        int pendingBytes, pendingCount;
        volatile boolean valid = true;
        volatile LogPolicy confirmed;

        Channel(String app, int uid, int pid, ILogPolicy observer) {
            this.app = app; this.uid = uid; this.pid = pid; this.observer = observer;
        }
        boolean caller() { return valid && Binder.getCallingUid() == uid && Binder.getCallingPid() == pid; }
        @Override public String[] policy() { return caller() ? policy.wire(app) : null; }
        @Override public int capabilities() { return caller() ? 5 : 0; }
        @Override public void applied(long generation, long version, int count, int total) {
            var current = policy;
            if (caller() && current.generation() == generation && current.version() == version
                    && count == 1 && total == 1 && confirmed != current) {
                confirmed = current;
                receiptsChanged.set(true);
                wake(250);
            }
        }
        @Override public void checkpoint(long generation, long version, ILogCheckpoint callback) {
            // Target channels have no access to the manager's persistence state.
        }

        @Override public int offer(long generation, long version, byte[] data) {
            if (!caller() || data == null || data.length > BatchCodec.MAX_BATCH_BYTES) return INVALID;
            var p = policy;
            if (p.generation() != generation || p.version() != version) return STALE;
            if (p.mode() == 0) return DISABLED;
            synchronized (DiagnosticRelay.this) {
                if (!valid) return STALE;
                if (!budgets.get(uid).reserve(data.length, 16384, 4) || !global.reserve(data.length, 131072, 128)) return BUSY;
            }
            List<DiagnosticEvent> values = new ArrayList<>();
            try {
                for (var event : BatchCodec.decode(data)) {
                    if (!p.allows(event.level(), app, SystemClock.elapsedRealtime())) return DISABLED;
                    values.add(TargetRecord.checked(event, source, scope, app));
                }
                if (values.isEmpty()) return INVALID;
                data = BatchCodec.encode(values);
            } catch (RuntimeException invalid) { return INVALID; }
            synchronized (DiagnosticRelay.this) {
                if (!valid || policy != p) return STALE;
                Budget budget = budgets.get(uid);
                if (pendingBytes + data.length > 65536 || budget.queued + data.length > 131072
                        || bytes + data.length > 524288 || records + values.size() > 1024) return BUSY;
                pending.add(new Batch(generation, version, data, values.size(), SystemClock.elapsedRealtime(), 0));
                records += values.size(); pendingCount += values.size();
                bytes += data.length; pendingBytes += data.length; budget.queued += data.length;
            }
            wake(1000);
            return ACCEPTED;
        }
    }

    private synchronized Batch take(Channel c) {
        if (!c.pending.isEmpty() && c.pending.peek().retryAt > SystemClock.elapsedRealtime()) return null;
        Batch batch = c.pending.poll();
        if (batch == null) return null;
        bytes -= batch.data.length; c.pendingBytes -= batch.data.length;
        budgets.get(c.uid).queued -= batch.data.length;
        records -= batch.size; c.pendingCount -= batch.size;
        return batch;
    }

    // Return an explicitly rejected batch to its original lane without sleeping on the relay.
    private synchronized boolean retry(Channel c, Batch b) {
        if (!atomicIngress || b.retryAt != 0 || !c.valid) return false;
        Budget budget = budgets.get(c.uid);
        if (c.pendingBytes + b.data.length > 65536 || budget.queued + b.data.length > 131072
                || bytes + b.data.length > 524288 || records + b.size > 1024) return false;
        c.pending.addFirst(new Batch(b.generation, b.version, b.data, b.size, b.time,
                SystemClock.elapsedRealtime() + 250));
        records += b.size; c.pendingCount += b.size;
        bytes += b.data.length; c.pendingBytes += b.data.length; budget.queued += b.data.length;
        return true;
    }

    private void reportPolicy() throws android.os.RemoteException {
        if (!canReportPolicy || !receiptsChanged.getAndSet(false)) return;
        int count = 0, total = 0;
        for (var c : channels.values()) {
            if (!c.valid) continue;
            total++;
            if (c.confirmed == policy) count++;
        }
        service.applied(policy.generation(), policy.version(), count, total);
    }

    private void disconnect() {
        if (dirty) {
            var result = new CompletableFuture<Boolean>();
            try {
                if (canCheckpoint && service != null) {
                    service.checkpoint(policy.generation(), policy.version(), new ILogCheckpoint.Stub() {
                        @Override public void finished(boolean synced) { result.complete(synced); }
                    });
                    if (!result.get(2, TimeUnit.SECONDS)) lost(Loss.CHECKPOINT_FAILED, 1);
                } else lost(Loss.CHECKPOINT_FAILED, 1);
            } catch (Exception unavailable) { lost(Loss.CHECKPOINT_FAILED, 1); }
        }
        dirty = canCheckpoint = canReportPolicy = atomicIngress = false;
        if (binding != null) try { context.unbindService(binding); } catch (RuntimeException ignored) { }
        binding = null; service = null;
    }

    private ILogIngress bind() throws Exception {
        CompletableFuture<ILogIngress> ready = new CompletableFuture<>();
        binding = new ServiceConnection() {
            public void onServiceConnected(ComponentName name, IBinder binder) { ready.complete(ILogIngress.Stub.asInterface(binder)); }
            public void onServiceDisconnected(ComponentName name) { ready.cancel(false); }
            public void onBindingDied(ComponentName name) { ready.cancel(false); }
            public void onNullBinding(ComponentName name) { ready.cancel(false); }
        };
        Intent intent = new Intent(ACTION).setClassName(Discovery.APP, Discovery.APP + ".diagnostics.store.LogIngestService");
        if (!context.bindService(intent, binding, Context.BIND_AUTO_CREATE)) throw new IllegalStateException();
        opened = SystemClock.elapsedRealtime();
        return ready.get(3, TimeUnit.SECONDS);
    }

    @Override protected void pump() {
        long now = SystemClock.elapsedRealtime();
        if (service != null && now - opened >= 60000) disconnect();
        if (!refresh.get() && local.size() == 0 && empty()) {
            if (service != null) try { reportPolicy(); }
            catch (android.os.RemoteException | RuntimeException unavailable) { disconnect(); return; }
            if (service != null && now - lastUse < 10000) wake(10000 - (now - lastUse));
            else disconnect();
            return;
        }
        try {
            if (service == null) {
                if (now < nextBind) { wake(nextBind - now); return; }
                if (!context.getSystemService(UserManager.class).isUserUnlocked()) { wake(15000); return; }
                nextBind = now + 30000;
                service = bind();
                try {
                    int flags = service.capabilities();
                    atomicIngress = (flags & 1) != 0;
                    canCheckpoint = (flags & 2) != 0;
                    canReportPolicy = (flags & 4) != 0;
                } catch (android.os.RemoteException | RuntimeException legacy) {
                    atomicIngress = canCheckpoint = false;
                }
                refresh.set(true);
            }
            if (refresh.getAndSet(false)) {
                LogPolicy next = LogPolicy.read(service.policy());
                if (next.generation() == 0) {
                    // Application starts the private writer asynchronously, before the first service bind.
                    if (SystemClock.elapsedRealtime() - opened >= 3000) throw new IllegalStateException();
                    refresh.set(true);
                    wake(200);
                    return;
                }
                boolean changed = !next.equals(policy);
                update(next);
                receiptsChanged.set(true);
                for (Channel c : channels.values()) try { c.observer.changed(next.wire(c.app)); }
                catch (Exception ignored) { /* Registration death retires this channel. */ }
                if (changed) DiagnosticRuntime.emit(DiagnosticCodes.Code.PIPELINE_RECOVER, DiagnosticLevel.INFO,
                        DiagnosticRole.SYSTEM, null, b -> b.authorityId(scope));
            }
            retry = 0;
            reportPolicy();
            lastUse = now;
            var events = local.drain(8);
            if (!events.isEmpty()) {
                var scoped = new ArrayList<DiagnosticEvent>(events.size());
                for (var event : events) scoped.add(event.toBuilder().authorityId(scope).bootScope(scope).build());
                int status = send(service, policy, scoped);
                if (status == STALE) refresh.set(true);
                if (status == ACCEPTED) dirty = true;
            }
            for (var c : channels.values()) {
                Batch b = take(c);
                if (b == null) continue;
                if (b.generation != policy.generation() || b.version != policy.version() || now - b.time > 300000) {
                    lost(now - b.time > 300000 ? Loss.EXPIRED : Loss.STALE, b.size); continue;
                }
                int result;
                try { result = service.offer(b.generation, b.version, b.data); }
                catch (android.os.RemoteException | RuntimeException failure) {
                    lost(Loss.UNKNOWN_DELIVERY, b.size);
                    throw failure;
                }
                if (result == ACCEPTED) dirty = true;
                if (result == BUSY && retry(c, b)) continue;
                if (result == STALE) refresh.set(true);
                if (result != ACCEPTED) lost(switch (result) {
                    case BUSY -> Loss.BUSY;
                    case STALE -> Loss.STALE;
                    case INVALID -> Loss.INVALID;
                    case DISABLED -> Loss.DISABLED;
                    default -> Loss.UNKNOWN_DELIVERY;
                }, b.size);
            }
            reportDrops(DiagnosticRole.SYSTEM);
            wake(250);
        } catch (Exception | LinkageError unavailable) {
            disconnect();
            refresh.set(true);
            nextBind = Math.max(nextBind, now + Math.min(300000L, 5000L << Math.min(6, retry++)));
            if (retry <= 6 || !empty() || local.size() > 0) wake(30000);
        }
    }

    private synchronized boolean empty() { return records == 0; }
}
