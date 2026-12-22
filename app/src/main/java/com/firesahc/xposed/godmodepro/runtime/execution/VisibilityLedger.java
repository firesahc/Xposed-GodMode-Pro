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

    public boolean owns(T item) { return owned.contains(item) && access.hidden(item); }

    public void reconcile(Set<T> wanted) {
        for (T item : new ArrayList<>(owned)) {
            if (wanted.contains(item) && access.hidden(item)) continue;
            owned.remove(item);
            if (access.hidden(item)) access.setHidden(item, false);
        }
        for (T item : wanted) {
            if (access.visible(item)) {
                owned.add(item);
                access.setHidden(item, true);
            }
        }
    }
}
