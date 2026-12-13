package com.mystify.core;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.view.View;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Mystify core shell.
 *
 * Phase 2 adds the real installed-app list and live RAM telemetry. Force-stop
 * (Shizuku/root) and protected apps arrive in Phase 3.
 */
public final class MainActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        wireBottomNav();
        bindTelemetry();
        loadApps();
    }

    private void wireBottomNav() {
        final View main = findViewById(R.id.nav_btn_main);
        final View settings = findViewById(R.id.nav_btn_settings);
        final View statistics = findViewById(R.id.nav_btn_statistics);

        View.OnClickListener listener = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                main.setSelected(v == main);
                settings.setSelected(v == settings);
                statistics.setSelected(v == statistics);
            }
        };

        main.setSelected(true);
        main.setOnClickListener(listener);
        settings.setOnClickListener(listener);
        statistics.setOnClickListener(listener);
    }

    private void bindTelemetry() {
        ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        TextView ramText = findViewById(R.id.ram_usage_text);
        if (am == null || ramText == null) {
            return;
        }
        ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(info);
        double totalGb = info.totalMem / 1_000_000_000d;
        double usedGb = (info.totalMem - info.availMem) / 1_000_000_000d;
        ramText.setText(getString(R.string.ram_usage, usedGb, totalGb));
    }

    private void loadApps() {
        PackageManager pm = getPackageManager();
        String self = getPackageName();
        List<AppListAdapter.Entry> entries = new ArrayList<>();

        for (ApplicationInfo info : pm.getInstalledApplications(0)) {
            if ((info.flags & ApplicationInfo.FLAG_INSTALLED) == 0) {
                continue;
            }
            if (self.equals(info.packageName)) {
                continue;
            }
            CharSequence label = info.loadLabel(pm);
            String name = label == null ? info.packageName : label.toString();
            if (name.length() == 0) {
                name = info.packageName;
            }
            entries.add(new AppListAdapter.Entry(name, info.packageName, info));
        }

        Collections.sort(entries, new Comparator<AppListAdapter.Entry>() {
            @Override
            public int compare(AppListAdapter.Entry a, AppListAdapter.Entry b) {
                return a.label.compareToIgnoreCase(b.label);
            }
        });

        ListView list = findViewById(R.id.app_list);
        TextView empty = findViewById(R.id.main_list_empty_state);
        TextView running = findViewById(R.id.running_apps);

        list.setAdapter(new AppListAdapter(this, entries));
        boolean isEmpty = entries.isEmpty();
        list.setVisibility(isEmpty ? View.GONE : View.VISIBLE);
        empty.setVisibility(isEmpty ? View.VISIBLE : View.GONE);
        if (running != null) {
            running.setText(getString(R.string.apps_count, entries.size()));
        }
    }
}
