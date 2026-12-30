package com.firesahc.xposed.godmodepro.runtime.execution;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

/** Only a successful VISIBLE -> GONE/INVISIBLE transition gives the module a value to restore. */
public final class VisibilityLedger<T> {
    public interface Access<T> {
        boolean visible(T item);
        boolean hidden(T item);
        void setHidden(T item, boolean hidden);
        default boolean hidden(T item, boolean invisible) { return hidden(item); }
        default void hide(T item, boolean invisible) { setHidden(item, true); }
    }

    private final Access<T> access;
    public enum Change { HIDDEN, SKIPPED, APPLY_FAILED, RESTORED, RESTORE_REQUESTED, RESTORE_FAILED, HOST_WRITE }
    private final long[] changes = new long[Change.values().length];

    public long drain(Change change) {
        long count = changes[change.ordinal()];
        changes[change.ordinal()] = 0;
        return count;
    }

    private void record(Change change) { changes[change.ordinal()]++; }
    private final Set<T> invisible = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<T> owned = Collections.newSetFromMap(new IdentityHashMap<>());

    public VisibilityLedger(Access<T> access) { this.access = access; }

    boolean owns(T item, boolean mode) { return owns(item) && mode == invisible.contains(item); }

    public boolean owns(T item) {
        try { return owned.contains(item) && access.hidden(item, invisible.contains(item)); }
        catch (RuntimeException ignored) { return false; }
    }

    /** A host write can transfer ownership even when it sets the same visibility. */
    public boolean tracks(T item) { return owned.contains(item); }

    public void reconcile(Set<T> wanted) {
        reconcile(wanted, Collections.emptySet());
    }

    void reconcile(Set<T> wanted, Set<T> keepSpace) {
        for (T item : new ArrayList<>(owned)) {
            releaseChanged(item, wanted.contains(item), keepSpace.contains(item));
        }
        for (T item : wanted) hide(item, keepSpace.contains(item), () -> true, () -> true);
    }

    boolean patch(T item, boolean keepSpace, BooleanSupplier current, BooleanSupplier sameBinding) {
        if (owned.contains(item)) releaseChanged(item, true, keepSpace);
        if (!current.getAsBoolean()) return false;
        hide(item, keepSpace, current, sameBinding);
        return current.getAsBoolean() && owns(item, keepSpace);
    }

    private void releaseChanged(T item, boolean wanted, boolean keepSpace) {
        try {
            if (!access.hidden(item, invisible.contains(item))) {
                owned.remove(item);
                invisible.remove(item);
                record(Change.HOST_WRITE);
            }
            else if (!wanted || invisible.contains(item) != keepSpace) {
                access.setHidden(item, false);
                if (access.visible(item)) {
                    owned.remove(item);
                    invisible.remove(item);
                    record(Change.RESTORED);
                } else record(Change.RESTORE_FAILED);
            }
        } catch (RuntimeException ignored) {
            record(Change.RESTORE_FAILED);
            // Retain the recovery obligation until another pass or final teardown.
        }
    }

    private void hide(T item, boolean keepSpace, BooleanSupplier current, BooleanSupplier sameBinding) {
        try {
            if (!access.visible(item)) {
                if (!owned.contains(item)) record(Change.SKIPPED);
                return;
            }
            if (!current.getAsBoolean()) return;
            access.hide(item, keepSpace);
            if (access.hidden(item, keepSpace) && sameBinding.getAsBoolean()) {
                owned.add(item);
                if (keepSpace) invisible.add(item);
                record(Change.HIDDEN);
            } else record(Change.APPLY_FAILED);
        } catch (RuntimeException ignored) {
            record(Change.APPLY_FAILED);
            // An unsuccessful write cannot confer restoration rights.
        }
    }

    void invalidate(Predicate<T> affected, boolean restore) {
        release(affected, restore, false);
    }

    void endBinding(Predicate<T> affected) {
        release(affected, true, true);
    }

    private void release(Predicate<T> affected, boolean restore, boolean terminal) {
        for (T item : new ArrayList<>(owned)) {
            if (!affected.test(item) || !owned.contains(item)) continue;
            boolean mode = invisible.contains(item);
            if (!restore || terminal) {
                owned.remove(item);
                invisible.remove(item);
            }
            if (!restore) {
                record(Change.HOST_WRITE);
                continue;
            }
            try {
                if (access.hidden(item, mode)) {
                    access.setHidden(item, false);
                    if (access.visible(item)) {
                        owned.remove(item);
                        invisible.remove(item);
                        record(Change.RESTORE_REQUESTED);
                    } else record(Change.RESTORE_FAILED);
                } else {
                    owned.remove(item);
                    invisible.remove(item);
                    record(Change.HOST_WRITE);
                }
            } catch (RuntimeException ignored) {
                record(Change.RESTORE_FAILED);
                // Only same-binding invalidations may retry. A recycled row has no old baseline.
            }
        }
    }

    public void dispose() {
        reconcile(Collections.emptySet());
        owned.clear();
        invisible.clear();
    }
}
