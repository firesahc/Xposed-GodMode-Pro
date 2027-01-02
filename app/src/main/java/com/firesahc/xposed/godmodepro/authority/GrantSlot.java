package com.firesahc.xposed.godmodepro.authority;

/** Accessed only under the Authority registry lock. */
final class GrantSlot<T> {
    private long revision;
    private T current;

    long revision() { return revision; }
    T current() { return current; }

    void require(long expected) {
        if (revision != expected) throw new IllegalStateException("Grant revision changed");
    }

    T replace(long expected, T next) {
        require(expected);
        T old = current;
        current = next;
        revision++;
        return old;
    }

    // Invalidation also expires requests made while the slot was empty.
    T clear() { return replace(revision, null); }
}
