package com.firesahc.xposed.godmodepro.runtime.execution;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;

/** Per binding, remember both the host baseline and the actual value after a successful write. */
public final class PropertyLedger<T> {
    public enum Key { WIDTH, HEIGHT, X, Y, ALPHA, CLICKABLE, TEXT, SIZE, IMAGE }
    public interface Access<T> {
        Object read(T view, Key key);
        Object resolve(T view, Key key, Object baseline, Object request);
        void write(T view, Key key, Object value);
    }
    private record Entry(Object baseline, Object request, Object applied) {}
    private final Access<T> access;
    private final IdentityHashMap<T, EnumMap<Key, Entry>> entries = new IdentityHashMap<>();

    public PropertyLedger(Access<T> access) { this.access = access; }

    public Object original(T view, Key key, Object actual) {
        var values = entries.get(view);
        Entry entry = values == null ? null : values.get(key);
        return entry != null && Objects.equals(entry.applied, actual) ? entry.baseline : actual;
    }

    boolean owns(T view, Map<Key, Object> expected) {
        var values = entries.get(view);
        for (var field : expected.entrySet()) {
            Entry entry = values == null ? null : values.get(field.getKey());
            if (entry == null || !entry.request.equals(field.getValue())) return false;
            try {
                if (!Objects.equals(access.read(view, field.getKey()), entry.applied)) return false;
            } catch (RuntimeException unavailable) { return false; }
        }
        return true;
    }

    void reconcile(Map<T, ? extends Map<Key, Object>> wanted) {
        for (T view : new ArrayList<>(entries.keySet())) {
            var values = entries.get(view);
            var next = wanted.get(view);
            for (Key key : new ArrayList<>(values.keySet())) {
                if (next == null || !next.containsKey(key)) restore(view, key, values);
            }
            if (values.isEmpty()) entries.remove(view);
        }
        wanted.forEach((view, fields) -> {
            var values = entries.computeIfAbsent(view, v -> new EnumMap<>(Key.class));
            fields.forEach((key, request) -> {
                try {
                    Object actual = access.read(view, key);
                    Entry previous = values.get(key);
                    if (previous != null && !Objects.equals(actual, previous.applied)) {
                        values.remove(key);
                        previous = null;
                    }
                    if (previous != null && previous.request.equals(request)) return;
                    Object baseline = previous == null ? actual : previous.baseline;
                    Object desired = access.resolve(view, key, baseline, request);
                    if (!Objects.equals(actual, desired)) {
                        // Record the intended value before calling host code. A custom setter may
                        // mutate the property and then throw, leaving no successful return to log.
                        values.put(key, new Entry(baseline, request, desired));
                        access.write(view, key, desired);
                    }
                    Object applied = access.read(view, key);
                    if (Objects.equals(applied, desired) || key == Key.TEXT
                            && applied instanceof CharSequence text && desired.toString().contentEquals(text)) values.put(key, new Entry(baseline, request, applied));
                    else if (previous != null) restore(view, key, values);
                } catch (RuntimeException refused) {
                    // Isolate unsupported properties. Never claim a refused write.
                    if (values.containsKey(key)) restore(view, key, values);
                }
            });
            if (values.isEmpty()) entries.remove(view);
        });
    }

    private void restore(T view, Key key, Map<Key, Entry> values) {
        Entry entry = values.get(key);
        try {
            if (!Objects.equals(entry.baseline, entry.applied)
                    && Objects.equals(access.read(view, key), entry.applied)) {
                access.write(view, key, entry.baseline);
                if (Objects.equals(access.read(view, key), entry.applied)) return;
            }
            values.remove(key);
        } catch (RuntimeException ignored) { /* Retry only while this binding survives. */ }
    }

    public void invalidate(Predicate<T> affected) {
        for (T view : new ArrayList<>(entries.keySet())) {
            if (!affected.test(view)) continue;
            var values = entries.get(view);
            for (Key key : new ArrayList<>(values.keySet())) restore(view, key, values);
            if (values.isEmpty()) entries.remove(view);
        }
    }
}
