package com.mystify.core;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.util.LruCache;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.List;

/**
 * Framework ListView adapter. Icons are cached by package name so scrolling
 * does not re-decode them; there is no third-party image library.
 */
public final class AppListAdapter extends BaseAdapter {

    public static final class Entry {
        public final String label;
        public final String packageName;
        public final ApplicationInfo info;
        public String status;
        public boolean running;
        public boolean protectedApp;
        public boolean slept;
        public long sleptAtMs;
        public long lastOpenedMs;
        public int autoSeconds;
        public long autoDeadlineMs;
        public int autoRemainingSec;

        public Entry(String label, String packageName, ApplicationInfo info, String status) {
            this.label = label;
            this.packageName = packageName;
            this.info = info;
            this.status = status;
        }
    }

    private final LayoutInflater inflater;
    private final PackageManager pm;
    private final List<Entry> entries;
    private final LruCache<String, Drawable> iconCache = new LruCache<>(96);
    private final String runningLabel;
    private final String autoLabel;
    private final String safeLabel;
    private final int colorRunning;
    private final int colorSafe;
    private final int colorVariant;

    public AppListAdapter(Context context, List<Entry> entries) {
        this.inflater = LayoutInflater.from(context);
        this.pm = context.getPackageManager();
        this.entries = entries;
        this.runningLabel = context.getString(R.string.status_running);
        this.autoLabel = context.getString(R.string.status_auto);
        this.safeLabel = context.getString(R.string.status_safe);
        this.colorRunning = context.getColor(R.color.karui_neon_green);
        this.colorSafe = context.getColor(R.color.karui_accent);
        this.colorVariant = context.getColor(R.color.karui_on_surface_variant);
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
        // Reset on every bind so recycled rows never keep a stale color.
        if (runningLabel.equals(entry.status)
                || (entry.status != null && entry.status.startsWith(autoLabel))) {
            holder.status.setTextColor(colorRunning);
            holder.status.setShadowLayer(10f, 0f, 0f, colorRunning);
        } else if (safeLabel.equals(entry.status)) {
            holder.status.setTextColor(colorSafe);
            holder.status.setShadowLayer(8f, 0f, 0f, colorSafe);
        } else {
            holder.status.setTextColor(colorVariant);
            holder.status.setShadowLayer(0f, 0f, 0f, colorVariant);
        }
        holder.icon.setImageDrawable(iconFor(entry));
        return convertView;
    }

    private Drawable iconFor(Entry entry) {
        Drawable cached = iconCache.get(entry.packageName);
        if (cached == null) {
            cached = entry.info.loadIcon(pm);
            if (cached != null) {
                iconCache.put(entry.packageName, cached);
            }
        }
        return cached;
    }

    private static final class ViewHolder {
        ImageView icon;
        TextView name;
        TextView pkg;
        TextView status;
    }
}
