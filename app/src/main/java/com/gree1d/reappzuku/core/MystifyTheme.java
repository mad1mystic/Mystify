package com.gree1d.reappzuku.core;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.appcompat.app.AppCompatDelegate;

/**
 * Mystify branding defaults.
 *
 * <p>Mystify is a product branch of ReAppzuku. Its identity is the Karui neon
 * theme (system-24 / Windows Mobile inspired): near-black ink surfaces, electric
 * violet primary and neon cyan accents. This migration runs once per install so
 * an existing ReAppzuku user sees the new theme after updating, while a user who
 * has deliberately picked another accent keeps it.</p>
 */
public final class MystifyTheme {

    private MystifyTheme() {
    }

    public static void ensureDefaults(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(
                PreferenceKeys.PREFERENCES_NAME, Context.MODE_PRIVATE);

        if (prefs.getBoolean(PreferenceKeys.KEY_MYSTIFY_THEME_INIT, false)) {
            return;
        }

        boolean hasExplicitAccent = prefs.contains(PreferenceKeys.KEY_ACCENT);
        int currentAccent = prefs.getInt(PreferenceKeys.KEY_ACCENT, AppConstants.ACCENT_SYSTEM);

        SharedPreferences.Editor editor = prefs.edit();
        // Only claim the default slot. A user who already picked a real accent keeps it.
        if (!hasExplicitAccent || currentAccent == AppConstants.ACCENT_SYSTEM) {
            editor.putInt(PreferenceKeys.KEY_ACCENT, AppConstants.ACCENT_KARUI);
            editor.putInt(PreferenceKeys.KEY_THEME, AppCompatDelegate.MODE_NIGHT_YES);
            editor.putBoolean(PreferenceKeys.KEY_AMOLED, false);
        }
        editor.putBoolean(PreferenceKeys.KEY_MYSTIFY_THEME_INIT, true);
        editor.apply();
    }
}
