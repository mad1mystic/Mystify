package com.gree1d.reappzuku.core;

import android.content.Context;

import com.gree1d.reappzuku.R;

/**
 * Single source of truth for the accent/theme picker.
 *
 * <p>The legacy accents still use the localised {@code settings_accent_labels}
 * array. The Karui family is appended at stable integer ids (see
 * {@link AppConstants}) so the mapping between a value and its theme style never
 * depends on array ordering.</p>
 */
public final class AccentCatalog {

    private AccentCatalog() {
    }

    /** Order shown in the picker: system, custom, legacy accents, then Karui. */
    public static int[] values() {
        return new int[]{
                AppConstants.ACCENT_SYSTEM,
                AppConstants.ACCENT_CUSTOM,
                AppConstants.ACCENT_INDIGO,
                AppConstants.ACCENT_CRIMSON,
                AppConstants.ACCENT_FOREST,
                AppConstants.ACCENT_SLATE,
                AppConstants.ACCENT_ROSE,
                AppConstants.ACCENT_AMBER,
                AppConstants.ACCENT_TEAL,
                AppConstants.ACCENT_TERRACOTA,
                AppConstants.ACCENT_MOCHA,
                AppConstants.ACCENT_OLIVE,
                AppConstants.ACCENT_STEEL,
                AppConstants.ACCENT_APRICOT,
                AppConstants.ACCENT_SKY,
                AppConstants.ACCENT_PAPAYA,
                AppConstants.ACCENT_LAVENDER,
                AppConstants.ACCENT_MINT,
                AppConstants.ACCENT_PEACH,
                AppConstants.ACCENT_POWDER,
                AppConstants.ACCENT_FOG,
                AppConstants.ACCENT_KARUI,
                AppConstants.ACCENT_KARUI_GRUVBOX,
                AppConstants.ACCENT_KARUI_CATPPUCCIN,
                AppConstants.ACCENT_KARUI_TOKYO,
                AppConstants.ACCENT_KARUI_MONOKAI,
                AppConstants.ACCENT_KARUI_CRT,
                AppConstants.ACCENT_KARUI_ROSEPINE,
                AppConstants.ACCENT_KARUI_EVERFOREST,
                AppConstants.ACCENT_KARUI_SOLARIZED,
                AppConstants.ACCENT_KARUI_MONOKAIPRO,
                AppConstants.ACCENT_KARUI_ZENBURN,
                AppConstants.ACCENT_KARUI_GRUVBOXMATERIAL,
        };
    }

    public static String label(Context context, int accent) {
        if (accent == AppConstants.ACCENT_CUSTOM) {
            return context.getString(R.string.settings_accent_custom_label);
        }
        switch (accent) {
            case AppConstants.ACCENT_KARUI:            return "Karui: Nord";
            case AppConstants.ACCENT_KARUI_GRUVBOX:    return "Karui: Gruvbox";
            case AppConstants.ACCENT_KARUI_CATPPUCCIN: return "Karui: Catppuccin";
            case AppConstants.ACCENT_KARUI_TOKYO:      return "Karui: Tokyo Night";
            case AppConstants.ACCENT_KARUI_MONOKAI:    return "Karui: Monokai";
            case AppConstants.ACCENT_KARUI_CRT:        return "Karui: CRT Amber";
            case AppConstants.ACCENT_KARUI_ROSEPINE:   return "Karui: Rosé Pine";
            case AppConstants.ACCENT_KARUI_EVERFOREST: return "Karui: Everforest";
            case AppConstants.ACCENT_KARUI_SOLARIZED:  return "Karui: Solarized";
            case AppConstants.ACCENT_KARUI_MONOKAIPRO: return "Karui: Monokai Pro";
            case AppConstants.ACCENT_KARUI_ZENBURN:    return "Karui: Zenburn";
            case AppConstants.ACCENT_KARUI_GRUVBOXMATERIAL: return "Karui: Gruvbox Material";
            default:
                String[] labels = context.getResources()
                        .getStringArray(R.array.settings_accent_labels);
                if (accent >= 0 && accent < labels.length) {
                    return labels[accent];
                }
                return "Default";
        }
    }

    public static int indexOf(int accent) {
        int[] all = values();
        for (int i = 0; i < all.length; i++) {
            if (all[i] == accent) {
                return i;
            }
        }
        return 0;
    }
}
