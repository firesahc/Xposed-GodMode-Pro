package com.firesahc.xposed.godmodepro.authority;

import java.util.HashMap;
import java.util.Map;

/** Guarded by Authority's registry lock. Each load owns its retries until replaced or retired. */
final class SnapshotLoads<T> {
    static final class Load {
        final String app;
        private Load(String app) { this.app = app; }
    }

    private final Map<String, T> snapshots = new HashMap<>();
    private final Map<String, Load> pending = new HashMap<>();

    T get(String app) { return snapshots.get(app); }

    Load initial(String app) {
        if (pending.containsKey(app) || snapshots.containsKey(app)) return null;
        return refresh(app);
    }

    Load refresh(String app) {
        Load load = new Load(app);
        pending.put(app, load);
        return load;
    }

    boolean current(Load load) { return pending.get(load.app) == load; }

    void publish(String app, T snapshot) {
        pending.remove(app);
        snapshots.put(app, snapshot);
    }

    void remove(String app) {
        pending.remove(app);
        snapshots.remove(app);
    }

    void clear() {
        pending.clear();
        snapshots.clear();
    }
}
