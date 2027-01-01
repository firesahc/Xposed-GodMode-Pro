package com.firesahc.xposed.godmodepro.manager.overlay;

import android.content.Context;
import android.content.SharedPreferences;

/** Persisted editor permission and toolbar preferences. No component lifecycle here. */
public final class EditorSettings {
    private EditorSettings() {}

    private static final String GENERATION = "generation";
    static final String TRANSPARENCY = "toolbar_transparency";
    public static final int MAX_TRANSPARENCY = 70;

    static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences("editor", Context.MODE_PRIVATE);
    }

    public static int toolbarTransparency(Context context) {
        return clampTransparency(preferences(context).getInt(TRANSPARENCY, 0));
    }

    public static void setToolbarTransparency(Context context, int percent) {
        preferences(context).edit().putInt(TRANSPARENCY, clampTransparency(percent)).apply();
    }

    private static int clampTransparency(int percent) {
        return Math.max(0, Math.min(MAX_TRANSPARENCY, percent));
    }

    static float toolbarAlpha(int percent) {
        return (100 - clampTransparency(percent)) / 100f;
    }

    static EditorAccess access(Context context) {
        var prefs = preferences(context);
        return new EditorAccess(prefs.getBoolean("enabled", false), prefs.getBoolean("shortcut", false),
                prefs.getLong(GENERATION, 0));
    }

    public static boolean enabled(Context context) { return access(context).enabled(); }

    public static long generation(Context context) { return access(context).generation(); }

    public static boolean shortcutEnabled(Context context) {
        return access(context).shortcut();
    }

    static void setEnabled(Context context, boolean allowed) {
        EditorAccess next = access(context).withEnabled(allowed);
        preferences(context).edit().putBoolean("enabled", allowed)
                .putLong(GENERATION, next.generation()).apply();
    }

    static void setShortcut(Context context, boolean enabled) {
        preferences(context).edit().putBoolean("shortcut", enabled).apply();
    }
}
