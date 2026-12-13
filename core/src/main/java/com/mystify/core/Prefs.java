package com.mystify.core;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashSet;
import java.util.Set;

/** Small SharedPreferences store. Only two things exist in core so far. */
public final class Prefs {

    private static final String FILE = "mystify_core";
    private static final String KEY_PROTECTED = "protected";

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
}
