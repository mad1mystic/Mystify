package com.mystify.core;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Small SharedPreferences store. Only two things exist in core so far. */
public final class Prefs {

    private static final String FILE = "mystify_core";
    private static final String KEY_PROTECTED = "protected";
    private static final String KEY_PAUSED = "paused";
    private static final String KEY_DOUBLE_TAP_KILL = "double_tap_kill";
    private static final String KEY_SHOW_ALL = "show_all_packages";
    private static final String PREFIX_AUTO = "auto_sec_";
    private static final String KEY_LAST_USED = "last_used_ms";
    private static final String KEY_ROOT_GRANTED = "root_granted";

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

    /** Snapshot of the protected package names (safe to iterate). */
    public Set<String> protectedPackages() {
        Set<String> current = prefs.getStringSet(KEY_PROTECTED, null);
        return current == null ? new HashSet<String>() : new HashSet<String>(current);
    }

    /**
     * Adds valid package names to the protected set in one durable write.
     * Returns the number of packages that were not already protected.
     */
    public int mergeProtected(Set<String> packages) {
        Set<String> current = prefs.getStringSet(KEY_PROTECTED, null);
        Set<String> next = current == null
                ? new HashSet<String>()
                : new HashSet<String>(current);
        int added = 0;
        if (packages != null) {
            for (String pkg : packages) {
                if (ProtectedBackup.isValidPackageName(pkg) && next.add(pkg)) {
                    added++;
                }
            }
        }
        if (added > 0 || current == null) {
            prefs.edit().putStringSet(KEY_PROTECTED, next).apply();
        }
        return added;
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

    /** Root was probed successfully before; retry quietly at startup. */
    public boolean isRootGranted() {
        return prefs.getBoolean(KEY_ROOT_GRANTED, false);
    }

    public void setRootGranted(boolean granted) {
        prefs.edit().putBoolean(KEY_ROOT_GRANTED, granted).apply();
    }

    /**
     * Merge newest last-used times and persist them. Entries for packages not
     * in {@code knownPackages} are dropped so uninstalled apps do not accumulate.
     */
    public void setLastUsed(Map<String, Long> values, Set<String> knownPackages) {
        Map<String, Long> merged = new HashMap<>();
        Set<String> raw = prefs.getStringSet(KEY_LAST_USED, null);
        if (raw != null) {
            for (String item : raw) {
                int separator = item.lastIndexOf('=');
                if (separator <= 0) continue;
                try {
                    merged.put(item.substring(0, separator),
                            Long.valueOf(Long.parseLong(item.substring(separator + 1))));
                } catch (NumberFormatException ignored) {
                    // Drop malformed entries.
                }
            }
        }
        for (Map.Entry<String, Long> entry : values.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) continue;
            Long previous = merged.get(entry.getKey());
            if (previous == null || entry.getValue() > previous) {
                merged.put(entry.getKey(), entry.getValue());
            }
        }
        Set<String> save = new HashSet<>();
        for (Map.Entry<String, Long> entry : merged.entrySet()) {
            if (knownPackages != null && !knownPackages.contains(entry.getKey())) continue;
            save.add(entry.getKey() + "=" + entry.getValue().longValue());
        }
        prefs.edit().putStringSet(KEY_LAST_USED, save).apply();
    }
}
