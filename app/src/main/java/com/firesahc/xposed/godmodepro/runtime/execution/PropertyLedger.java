package com.firesahc.xposed.godmodepro.runtime.execution;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

/** Per binding, remember both the host baseline and the actual value after a successful write. */
public final class PropertyLedger<T> {
    public enum Key { WIDTH, HEIGHT, ALPHA, CLICKABLE, TEXT, SIZE, IMAGE }
    public interface Access<T> {
        Object read(T view, Key key);
        Object resolve(T view, Key key, Object request);
        void write(T view, Key key, Object value);
        /** Null means there are no layout parameters. A read failure must propagate. */
        default Object sizeOwner(T view) { return view; }
        default void writeSize(T view, Object owner, Integer width, Integer height) {
            if (width != null) write(view, Key.WIDTH, width);
            if (height != null && owner == sizeOwner(view)) write(view, Key.HEIGHT, height);
        }
    }
    private record Entry(Object baseline, Object request, Object applied, Object owner) {}
    private static boolean size(Key key) { return key == Key.WIDTH || key == Key.HEIGHT; }
    private long bindingRevision;
    private final Access<T> access;
    private final IdentityHashMap<T, EnumMap<Key, Entry>> entries = new IdentityHashMap<>();

    public PropertyLedger(Access<T> access) { this.access = access; }

    Object sizeOwner(T view) { return access.sizeOwner(view); }
    public boolean supportsSize(T view) { return sizeOwner(view) != null; }

    public Object original(T view, Key key, Object actual) {
        var values = entries.get(view);
        Entry entry = values == null ? null : values.get(key);
        if (entry == null || !Objects.equals(entry.applied, actual)) return actual;
        return !size(key) || access.sizeOwner(view) == entry.owner ? entry.baseline : actual;
    }

    boolean owns(T view, Map<Key, Object> expected) {
        var values = entries.get(view);
        for (var field : expected.entrySet()) {
            Entry entry = values == null ? null : values.get(field.getKey());
            if (entry == null || !entry.request.equals(field.getValue())) return false;
            try {
                if (size(field.getKey()) && access.sizeOwner(view) != entry.owner) return false;
                if (!Objects.equals(access.read(view, field.getKey()), entry.applied)) return false;
            } catch (RuntimeException unavailable) { return false; }
        }
        return true;
    }

    void reconcile(Map<T, ? extends Map<Key, Object>> wanted) {
        long revision = bindingRevision;
        for (T view : new ArrayList<>(entries.keySet())) {
            if (revision != bindingRevision) return;
            var values = entries.get(view);
            var next = wanted.get(view);
            if (next == null) reconcileSize(view, values, Map.of());
            for (Key key : new ArrayList<>(values.keySet())) {
                if (revision != bindingRevision) return;
                if (!size(key) && (next == null || !next.containsKey(key))) restore(view, key, values);
            }
            if (values.isEmpty() && entries.get(view) == values) entries.remove(view);
        }
        BooleanSupplier current = () -> revision == bindingRevision;
        wanted.forEach((view, fields) -> writeFields(view, fields, null, false, current));
    }

    /** Local updates have no authority over omitted fields, including the other size axis. */
    void patch(T view, Object owner, Map<Key, Object> fields, BooleanSupplier current) {
        long revision = bindingRevision;
        if (!current.getAsBoolean()) return;
        if (fields.containsKey(Key.WIDTH) || fields.containsKey(Key.HEIGHT)) {
            if (owner == null || owner != access.sizeOwner(view)) return;
        }
        writeFields(view, fields, owner, true, () -> revision == bindingRevision && current.getAsBoolean());
    }

    private void writeFields(T view, Map<Key, Object> fields, Object expectedOwner,
                             boolean patch, BooleanSupplier current) {
        if (!current.getAsBoolean()) return;
        var values = entries.computeIfAbsent(view, v -> new EnumMap<>(Key.class));
        if (!patch || fields.containsKey(Key.WIDTH) || fields.containsKey(Key.HEIGHT))
            reconcileSize(view, values, fields, expectedOwner, patch, current);
        fields.forEach((key, request) -> {
            if (!current.getAsBoolean() || size(key)) return;
            try {
                Object actual = access.read(view, key);
                if (!current.getAsBoolean()) return;
                Entry previous = values.get(key);
                if (previous != null && !Objects.equals(actual, previous.applied)) {
                    values.remove(key);
                    previous = null;
                }
                if (previous != null && previous.request.equals(request)) return;
                Object baseline = previous == null ? actual : previous.baseline;
                Object desired = access.resolve(view, key, request);
                if (!current.getAsBoolean()) return;
                if (!Objects.equals(actual, desired)) {
                    // Record the intended value before calling host code. A custom setter may
                    // mutate the property and then throw, leaving no successful return to log.
                    Entry staged = new Entry(baseline, request, desired, null);
                    values.put(key, staged);
                    access.write(view, key, desired);
                    if (!current.getAsBoolean()) {
                        // A TextWatcher can add a child and end the batch while TextView converts
                        // String to a styled buffer. Finish recording this write only, never rebind.
                        if (key == Key.TEXT && entries.get(view) == values && values.get(key) == staged) {
                            Object buffer = access.read(view, key);
                            if (buffer instanceof CharSequence text && desired.toString().contentEquals(text)
                                    && entries.get(view) == values && values.get(key) == staged)
                                values.put(key, new Entry(baseline, request, buffer, null));
                        }
                        return;
                    }
                }
                Object applied = access.read(view, key);
                if (!current.getAsBoolean()) return;
                if (Objects.equals(applied, desired) || key == Key.TEXT
                        && applied instanceof CharSequence text && desired.toString().contentEquals(text)) values.put(key, new Entry(baseline, request, applied, null));
                else if (previous != null) restore(view, key, values);
            } catch (RuntimeException refused) {
                // Isolate unsupported properties. Never claim a refused write.
                if (current.getAsBoolean() && values.containsKey(key)) restore(view, key, values);
            }
        });
        if (values.isEmpty() && entries.get(view) == values) entries.remove(view);
    }

    // Both dimensions share a mutable LayoutParams. Capture both baselines before calling
    // the host, but keep independent ownership when only one axis is changed or restored.
    private record Axis(Key key, Entry previous, Entry wanted, Integer write) {}

    private Axis prepare(T view, Object owner, Key key, Map<Key, Entry> values, Map<Key, Object> fields) {
        Entry previous = values.get(key);
        Integer request = (Integer) fields.get(key);
        if (previous == null && request == null) return null;
        Object actual = access.read(view, key);
        if (previous != null && (owner != previous.owner || !Objects.equals(actual, previous.applied)))
            previous = null;
        if (previous != null && previous.request.equals(request)) return null;
        Object baseline = previous == null ? actual : previous.baseline;
        Entry wanted = request == null ? null : new Entry(baseline, request, request, owner);
        Integer desired = request == null ? (Integer) baseline : request;
        return new Axis(key, previous, wanted, Objects.equals(actual, desired) ? null : desired);
    }

    private void reconcileSize(T view, Map<Key, Entry> values, Map<Key, Object> fields) {
        reconcileSize(view, values, fields, null, false, () -> true);
    }

    private void reconcileSize(T view, Map<Key, Entry> values, Map<Key, Object> fields,
                               Object expectedOwner, boolean patch, BooleanSupplier current) {
        if (!values.containsKey(Key.WIDTH) && !values.containsKey(Key.HEIGHT)
                && !fields.containsKey(Key.WIDTH) && !fields.containsKey(Key.HEIGHT)) return;
        long revision = bindingRevision;
        Object owner;
        Axis width, height;
        try {
            owner = access.sizeOwner(view);
            if (expectedOwner != null && owner != expectedOwner) return;
            if (owner == null) {
                values.remove(Key.WIDTH);
                values.remove(Key.HEIGHT);
                return;
            }
            if (!current.getAsBoolean()) return;
            width = patch && !fields.containsKey(Key.WIDTH) ? null : prepare(view, owner, Key.WIDTH, values, fields);
            if (!current.getAsBoolean()) return;
            height = patch && !fields.containsKey(Key.HEIGHT) ? null : prepare(view, owner, Key.HEIGHT, values, fields);
            if (owner != access.sizeOwner(view) || bindingRevision != revision || !current.getAsBoolean()) return;
        } catch (RuntimeException unavailable) {
            return; // Cannot prove ownership yet. Keep pending restores for this binding.
        }
        Integer w = stage(values, width);
        Integer h = stage(values, height);
        if (w == null && h == null) return;
        boolean failed = false;
        try {
            access.writeSize(view, owner, w, h);
        } catch (RuntimeException refused) {
            failed = true; // The host may have mutated both values before throwing.
        }
        if (bindingRevision == revision && current.getAsBoolean()) verifySize(view, values, width, owner, failed);
        if (bindingRevision == revision && current.getAsBoolean()) verifySize(view, values, height, owner, failed);
    }

    private static Integer stage(Map<Key, Entry> values, Axis axis) {
        if (axis == null) return null;
        if (axis.wanted != null) values.put(axis.key, axis.wanted);
        else if (axis.write == null) values.remove(axis.key);
        return axis.write;
    }

    private void verifySize(T view, Map<Key, Entry> values, Axis axis, Object owner, boolean failed) {
        if (axis == null || axis.write == null) return;
        try {
            if (owner != access.sizeOwner(view)) {
                values.remove(axis.key);
                return;
            }
            Object actual = access.read(view, axis.key);
            if (axis.previous != null && Objects.equals(axis.previous.applied, actual)) {
                values.put(axis.key, axis.previous);
                return;
            }
            if (axis.wanted == null || !Objects.equals(axis.wanted.applied, actual))
                values.remove(axis.key);
            else if (failed) restore(view, axis.key, values);
        } catch (RuntimeException unavailable) {
            if (axis.wanted != null) restore(view, axis.key, values);
        }
    }

    private void restore(T view, Key key, Map<Key, Entry> values) {
        Entry entry = values.get(key);
        if (entry == null) return;
        try {
            if (!Objects.equals(entry.baseline, entry.applied)
                    && (!size(key) || entry.owner == access.sizeOwner(view))
                    && Objects.equals(access.read(view, key), entry.applied)) {
                if (size(key)) {
                    access.writeSize(view, entry.owner, key == Key.WIDTH ? (Integer) entry.baseline : null,
                            key == Key.HEIGHT ? (Integer) entry.baseline : null);
                } else access.write(view, key, entry.baseline);
                if (Objects.equals(access.read(view, key), entry.applied)) return;
            }
            values.remove(key);
        } catch (RuntimeException ignored) { /* Retry only while this binding survives. */ }
    }

    public void invalidate(Predicate<T> affected) {
        release(affected, false);
    }

    /** A recycled view can have the same values in its next row. Never retry past this boundary. */
    public void endBinding(Predicate<T> affected) {
        bindingRevision++;
        release(affected, true);
    }

    private void release(Predicate<T> affected, boolean terminal) {
        for (T view : new ArrayList<>(entries.keySet())) {
            if (!affected.test(view)) continue;
            var values = terminal ? entries.remove(view) : entries.get(view);
            if (values == null) continue;
            reconcileSize(view, values, Map.of());
            for (Key key : new ArrayList<>(values.keySet())) if (!size(key)) restore(view, key, values);
            if (!terminal && values.isEmpty() && entries.get(view) == values) entries.remove(view);
        }
    }
}
