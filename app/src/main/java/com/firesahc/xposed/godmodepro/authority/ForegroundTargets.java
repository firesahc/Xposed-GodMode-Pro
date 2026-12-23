package com.firesahc.xposed.godmodepro.authority;

import android.app.ActivityManager.RunningAppProcessInfo;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Guarded by the authority lock. Focus is a process hint, never a window identifier. */
final class ForegroundTargets {
    private final Set<String> visible = new HashSet<>();
    private final Set<String> focused = new HashSet<>();

    static boolean eligible(int importance, boolean automatic) {
        return importance == RunningAppProcessInfo.IMPORTANCE_FOREGROUND
                || !automatic && importance == RunningAppProcessInfo.IMPORTANCE_VISIBLE;
    }

    void report(String key, boolean visible, boolean hasFocus) {
        if (visible) this.visible.add(key);
        else this.visible.remove(key);
        if (visible && hasFocus) focused.add(key);
        else focused.remove(key);
    }

    List<String> options() {
        List<String> keys = new ArrayList<>(visible);
        Collections.sort(keys);
        return keys;
    }

    boolean visible(String key) { return visible.contains(key); }

    String candidate() { return focused.size() == 1 ? focused.iterator().next() : null; }

    boolean accepts(String key) { return key != null && key.equals(candidate()); }
}
