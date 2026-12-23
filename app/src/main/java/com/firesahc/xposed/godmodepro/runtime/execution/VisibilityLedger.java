package com.firesahc.xposed.godmodepro.runtime.execution;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/** Only a successful VISIBLE -> GONE transition gives the module a value to restore. */
public final class VisibilityLedger<T> {
    public interface Access<T> {
        boolean visible(T item);
        boolean hidden(T item);
        void setHidden(T item, boolean hidden);
    }

    private final Access<T> access;
    private final Set<T> owned = Collections.newSetFromMap(new IdentityHashMap<>());

    public VisibilityLedger(Access<T> access) { this.access = access; }

    public boolean owns(T item) {
        try { return owned.contains(item) && access.hidden(item); }
        catch (RuntimeException ignored) { return false; }
    }

    public void reconcile(Set<T> wanted) {
        for (T item : new ArrayList<>(owned)) {
            try {
                if (!access.hidden(item)) owned.remove(item);
                else if (!wanted.contains(item)) {
                    access.setHidden(item, false);
                    if (!access.hidden(item)) owned.remove(item);
                }
            } catch (RuntimeException ignored) {
                // Retain the recovery obligation until another pass or final teardown.
            }
        }
        for (T item : wanted) {
            try {
                if (!access.visible(item)) continue;
                access.setHidden(item, true);
                if (access.hidden(item)) owned.add(item);
            } catch (RuntimeException ignored) {
                // An unsuccessful write cannot confer restoration rights.
            }
        }
    }

    public void dispose() {
        reconcile(Collections.emptySet());
        owned.clear();
    }
}
