package com.mystify.core;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.util.LruCache;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.List;
import java.util.Locale;

/**
 * Framework ListView adapter. Icons are downscaled to 96px bitmaps and cached
 * by byte size (not count): full-size app icons cost ~0.5-1 MB each in native
 * heap, which dominated Mystify's RAM. 96px at row size (~40dp) is plenty.
 */
public final class AppListAdapter extends BaseAdapter {

    private static final int ICON_PX = 96;
    private static final int ICON_CACHE_BYTES = 1 * 1024 * 1024;

    public static final class Entry {
        public final String label;
        public final String packageName;
        public final ApplicationInfo info;
        public String status;
        public boolean running;
        public boolean paused;
        public boolean protectedApp;
        public boolean slept;
        public boolean stopped;
        public long sleptAtMs;
        public long lastOpenedMs;
        public int autoSeconds;
        public long autoDeadlineMs;
        public int autoRemainingSec;
        public long ramPssKb = -1L;

        public Entry(String label, String packageName, ApplicationInfo info, String status) {
            this.label = label;
            this.packageName = packageName;
            this.info = info;
            this.status = status;
        }
    }

    private final LayoutInflater inflater;
    private final PackageManager pm;
    private final Resources resources;
    private final List<Entry> entries;
    private final LruCache<String, Drawable> iconCache;
    private final String runningLabel;
    private final String autoLabel;
    private final String safeLabel;
    private final int colorRunning;
    private final int colorSafe;
    private final int colorVariant;
    private final int colorRam;
    private final int colorNeonMagenta;
    private final String ramUnknown;

    public AppListAdapter(Context context, List<Entry> entries) {
        this.inflater = LayoutInflater.from(context);
        this.pm = context.getPackageManager();
        this.resources = context.getResources();
        this.entries = entries;
        this.iconCache = new LruCache<String, Drawable>(ICON_CACHE_BYTES) {
            @Override
            protected int sizeOf(String key, Drawable value) {
                if (value instanceof BitmapDrawable) {
                    return ((BitmapDrawable) value).getBitmap().getByteCount();
                }
                return ICON_PX * ICON_PX * 4;
            }
        };
        this.runningLabel = context.getString(R.string.status_running);
        this.autoLabel = context.getString(R.string.status_auto);
        this.safeLabel = context.getString(R.string.status_safe);
        this.colorRunning = context.getColor(R.color.karui_neon_green);
        this.colorSafe = context.getColor(R.color.karui_accent);
        this.colorVariant = context.getColor(R.color.karui_on_surface_variant);
        this.colorRam = context.getColor(R.color.karui_neon_green);
        this.colorNeonMagenta = context.getColor(R.color.karui_neon_magenta);
        this.ramUnknown = context.getString(R.string.ram_unknown_value);
    }

    @Override
    public int getCount() {
        return entries.size();
    }

    @Override
    public Entry getItem(int position) {
        return entries.get(position);
    }

    @Override
    public long getItemId(int position) {
        return entries.get(position).packageName.hashCode();
    }

    @Override
    public boolean hasStableIds() {
        return true;
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        ViewHolder holder;
        if (convertView == null) {
            convertView = inflater.inflate(R.layout.item_app, parent, false);
            holder = new ViewHolder();
            holder.icon = convertView.findViewById(R.id.app_icon);
            holder.name = convertView.findViewById(R.id.app_name);
            holder.pkg = convertView.findViewById(R.id.app_package);
            holder.ram = convertView.findViewById(R.id.app_ram);
            holder.pauseIcon = convertView.findViewById(R.id.app_pause_icon);
            holder.dot = convertView.findViewById(R.id.app_dot);
            holder.status = convertView.findViewById(R.id.app_status);
            convertView.setTag(holder);
        } else {
            holder = (ViewHolder) convertView.getTag();
        }

        Entry entry = entries.get(position);
        holder.name.setText(entry.label);
        holder.pkg.setText(entry.packageName);
        holder.status.setText(entry.status);
        // RUNNING glows neon green; SAFE is accent; the rest stays muted.
        // No shadow layers per row: they force per-row offscreen layers
        // (graphics RAM churn while scrolling). Color alone distinguishes.
        // Reset on every bind so recycled rows never keep a stale color.
        if (runningLabel.equals(entry.status)
                || (entry.status != null && entry.status.startsWith(autoLabel))) {
            holder.status.setTextColor(colorRunning);
        } else if (safeLabel.equals(entry.status)
                || (entry.status != null && entry.status.startsWith(safeLabel + " "))) {
            holder.status.setTextColor(colorSafe);
        } else {
            holder.status.setTextColor(colorVariant);
        }
        holder.icon.setImageDrawable(iconFor(entry));
        if (holder.pauseIcon != null) {
            holder.pauseIcon.setVisibility(
                    entry.running && entry.paused ? View.VISIBLE : View.GONE);
        }
        if (holder.dot != null) {
            // Status dot: green for SAFE/RUNNING apps, magenta-red for
            // force-closed (SLEPT) apps.
            if (entry.slept) {
                holder.dot.setColorFilter(colorNeonMagenta);
                holder.dot.setVisibility(View.VISIBLE);
            } else if (entry.protectedApp || entry.running) {
                holder.dot.setColorFilter(colorRunning);
                holder.dot.setVisibility(View.VISIBLE);
            } else {
                holder.dot.setVisibility(View.GONE);
            }
        }
        if (holder.ram != null) {
            if (entry.ramPssKb >= 0L) {
                holder.ram.setText(formatRam(entry.ramPssKb));
                holder.ram.setTextColor(colorRam);
            } else {
                holder.ram.setText(ramUnknown);
                holder.ram.setTextColor(colorVariant);
            }
        }
        return convertView;
    }

    private static String formatRam(long kb) {
        long mb = Math.round(kb / 1024.0);
        if (mb < 1024L) {
            return "RAM " + mb + " MB";
        }
        return "RAM " + String.format(Locale.US, "%.1f GB", kb / (1024.0 * 1024.0));
    }

    /** Drops all cached icon bitmaps (called when backgrounded/trimmed). */
    public void clearIconCache() {
        iconCache.evictAll();
    }

    private Drawable iconFor(Entry entry) {
        Drawable cached = iconCache.get(entry.packageName);
        if (cached != null) {
            return cached;
        }
        Drawable raw = null;
        // First try the cached ApplicationInfo; if its APK path is stale
        // (IOException on fresh/updated installs), re-query PackageManager.
        for (int attempt = 0; attempt < 2 && raw == null; attempt++) {
            ApplicationInfo info = entry.info;
            try {
                if (attempt == 1) {
                    ApplicationInfo fresh = pm.getApplicationInfo(
                            entry.packageName, 0);
                    if (fresh != null) {
                        info = fresh;
                    }
                }
                // If the cached APK is gone (uninstalled/updated), skip this attempt; the
                // next one re-queries PackageManager in case the cached path is
                // stale but the installed APK is still valid.
                if (info.sourceDir != null
                        && !new java.io.File(info.sourceDir).exists()) {
                    continue;
                }
                raw = info.loadIcon(pm);
            } catch (Throwable ignored) {
                raw = null;
            }
        }
        if (raw == null) {
            Drawable fallback = null;
            try {
                fallback = pm.getDefaultActivityIcon();
            } catch (Throwable ignored) {
                fallback = null;
            }
            if (fallback == null) {
                try {
                    fallback = resources.getDrawable(
                            android.R.drawable.sym_def_app_icon, null);
                } catch (Throwable ignored) {
                    fallback = null;
                }
            }
            if (fallback == null) {
                // Last resort: a plain coloured square so the row is never blank.
                try {
                    fallback = new android.graphics.drawable.ColorDrawable(
                            0xFF888888);
                } catch (Throwable ignored) {
                    fallback = null;
                }
            }
            return fallback;
        }
        cached = toIconBitmap(raw);
        if (cached == null) {
            cached = raw;
        }
        if (cached != null) {
            iconCache.put(entry.packageName, cached);
        }
        return cached;
    }

    private Drawable toIconBitmap(Drawable drawable) {
        if (drawable == null) {
            return null;
        }
        // Only downscale plain bitmap icons; adaptive/vector icons (and
        // anything we can't safely rasterise) are handed to ImageView as-is
        // so their layers render instead of coming out blank.
        if (!(drawable instanceof BitmapDrawable)) {
            return drawable;
        }
        Bitmap sourceBitmap = ((BitmapDrawable) drawable).getBitmap();
        if (sourceBitmap == null) {
            return drawable;
        }
        if (sourceBitmap.getWidth() <= ICON_PX
                && sourceBitmap.getHeight() <= ICON_PX) {
            return drawable;
        }
        try {
            Bitmap scaled = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(scaled);
            drawable.setBounds(0, 0, ICON_PX, ICON_PX);
            drawable.draw(canvas);
            return new BitmapDrawable(resources, scaled);
        } catch (Throwable ignored) {
            return drawable;
        }
    }

    private static final class ViewHolder {
        ImageView icon;
        TextView name;
        TextView pkg;
        TextView ram;
        ImageView pauseIcon;
        ImageView dot;
        TextView status;
    }
}
