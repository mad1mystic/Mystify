package com.mystify.core;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashSet;
import java.util.Set;

/** Small SharedPreferences store. Only two things exist in core so far. */
public final class Prefs {

    private static final String FILE = "mystify_core";
    private static final String KEY_PROTECTED = "protected";
    private static final String KEY_PAUSED = "paused";
    private static final String KEY_DOUBLE_TAP_KILL = "double_tap_kill";
    private static final String KEY_SHOW_ALL = "show_all_packages";
    private static final String PREFIX_AUTO = "auto_sec_";

    private final SharedPreferences prefs;

    public Prefs(Context context) {
        this.prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public boolean isProtected(String packageName) {
        Set<String> current = prefs.getStringSet(KEY_PROTECTED, null);
        return current != null && current.contains(packageName);
    }

    public void setProtected(String packageName, boolean protect) {
        Set<String> current = prefs.getStringSet(KEY_PROTECTED, null);
        Set<String> next = current == null
                ? new HashSet<String>()
                : new HashSet<String>(current);
        if (protect) {
            next.add(packageName);
        } else {
            next.remove(packageName);
        }
        prefs.edit().putStringSet(KEY_PROTECTED, next).apply();
    }

    public int protectedCount() {
        Set<String> current = prefs.getStringSet(KEY_PROTECTED, null);
        return current == null ? 0 : current.size();
    }

    public boolean isPaused(String packageName) {
        Set<String> current = prefs.getStringSet(KEY_PAUSED, null);
        return current != null && current.contains(packageName);
    }

    public void setPaused(String packageName, boolean paused) {
        Set<String> current = prefs.getStringSet(KEY_PAUSED, null);
        Set<String> next = current == null
                ? new HashSet<String>()
                : new HashSet<String>(current);
        if (paused) {
            next.add(packageName);
        } else {
            next.remove(packageName);
        }
        prefs.edit().putStringSet(KEY_PAUSED, next).apply();
    }

    public void clearProtected() {
        prefs.edit().putStringSet(KEY_PROTECTED, new HashSet<String>()).apply();
    }

    public boolean isDoubleTapKill() {
        return prefs.getBoolean(KEY_DOUBLE_TAP_KILL, true);
    }

    public void setDoubleTapKill(boolean enabled) {
        prefs.edit().putBoolean(KEY_DOUBLE_TAP_KILL, enabled).apply();
    }

    public boolean isShowAllPackages() {
        return prefs.getBoolean(KEY_SHOW_ALL, false);
    }

    public void setShowAllPackages(boolean showAll) {
        prefs.edit().putBoolean(KEY_SHOW_ALL, showAll).apply();
    }

    /** Auto-close delay in seconds for a package; 0 means Auto is off. */
    public int getAutoSeconds(String packageName) {
        return prefs.getInt(PREFIX_AUTO + packageName, 0);
    }

    public void setAutoSeconds(String packageName, int seconds) {
        if (seconds <= 0) {
            prefs.edit().remove(PREFIX_AUTO + packageName).apply();
        } else {
            prefs.edit().putInt(PREFIX_AUTO + packageName, seconds).apply();
        }
    }
}
