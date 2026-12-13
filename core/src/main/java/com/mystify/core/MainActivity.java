package com.mystify.core;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import rikka.shizuku.Shizuku;

/**
 * Mystify core shell.
 *
 * Phase 3: launchable-app list, Shizuku/root force-stop, double-tap to kill,
 * single tap for options, protected apps.
 */
public final class MainActivity extends Activity {

    private static final String TAG = "MystifyCore";
    private static final long DOUBLE_TAP_MS = 400L;

    private Prefs prefs;
    private AppListAdapter adapter;
    private List<AppListAdapter.Entry> entries;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private long lastTapTime;
    private int lastTapPosition = -1;

    private final Shizuku.OnRequestPermissionResultListener shizukuListener =
            new Shizuku.OnRequestPermissionResultListener() {
                @Override
                public void onRequestPermissionResult(int requestCode, int grantResult) {
                    if (requestCode != Privilege.REQUEST_CODE) {
                        return;
                    }
                    if (grantResult == PackageManager.PERMISSION_GRANTED) {
                        toast(getString(R.string.shizuku_granted));
                    } else {
                        toast(getString(R.string.shizuku_denied));
                    }
                }
            };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new Prefs(this);
        setContentView(R.layout.activity_main);
        wireBottomNav();
        bindTelemetry();
        loadApps();
        try {
            Shizuku.addRequestPermissionResultListener(shizukuListener);
        } catch (Throwable ignored) {
            // Shizuku manager not installed; root still works.
        }
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        executor.shutdownNow();
        try {
            Shizuku.removeRequestPermissionResultListener(shizukuListener);
        } catch (Throwable ignored) {
        }
        super.onDestroy();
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
        entries = new ArrayList<>();

        Set<String> launchable = launchablePackages(pm);
        for (ApplicationInfo info : pm.getInstalledApplications(0)) {
            if ((info.flags & ApplicationInfo.FLAG_INSTALLED) == 0) {
                continue;
            }
            if (self.equals(info.packageName) || !launchable.contains(info.packageName)) {
                continue;
            }
            CharSequence label = info.loadLabel(pm);
            String name = label == null ? info.packageName : label.toString();
            if (name.length() == 0) {
                name = info.packageName;
            }
            String status = prefs.isProtected(info.packageName)
                    ? getString(R.string.status_safe)
                    : getString(R.string.status_unknown);
            entries.add(new AppListAdapter.Entry(name, info.packageName, info, status));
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

        adapter = new AppListAdapter(this, entries);
        list.setAdapter(adapter);
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                handleRowTap(position);
            }
        });

        boolean isEmpty = entries.isEmpty();
        list.setVisibility(isEmpty ? View.GONE : View.VISIBLE);
        empty.setVisibility(isEmpty ? View.VISIBLE : View.GONE);
        if (running != null) {
            running.setText(getString(R.string.apps_count, entries.size()));
        }
    }

    private static Set<String> launchablePackages(PackageManager pm) {
        Set<String> packages = new HashSet<>();
        Intent intent = new Intent(Intent.ACTION_MAIN);
        intent.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> resolved = pm.queryIntentActivities(intent, 0);
        for (ResolveInfo info : resolved) {
            if (info.activityInfo != null) {
                packages.add(info.activityInfo.packageName);
            }
        }
        return packages;
    }

    private void handleRowTap(int position) {
        long now = SystemClock.uptimeMillis();
        long delta = now - lastTapTime;
        Log.d(TAG, "tap pos=" + position + " delta=" + delta + " last=" + lastTapPosition);
        if (position == lastTapPosition && delta < DOUBLE_TAP_MS) {
            Log.d(TAG, "double tap -> kill " + position);
            lastTapPosition = -1;
            lastTapTime = 0L;
            handler.removeCallbacksAndMessages(null);
            requestKill(adapter.getItem(position));
            return;
        }
        lastTapTime = now;
        lastTapPosition = position;
        final int tapped = position;
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (lastTapPosition == tapped) {
                    lastTapPosition = -1;
                    showOptions(adapter.getItem(tapped));
                }
            }
        }, DOUBLE_TAP_MS);
    }

    private void showOptions(final AppListAdapter.Entry entry) {
        final boolean protectedNow = prefs.isProtected(entry.packageName);
        String[] items = new String[]{
                getString(R.string.action_force_stop),
                getString(protectedNow ? R.string.action_unprotect : R.string.action_protect),
                getString(R.string.action_app_info)
        };
        new AlertDialog.Builder(this)
                .setTitle(entry.label)
                .setItems(items, new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        if (which == 0) {
                            requestKill(entry);
                        } else if (which == 1) {
                            prefs.setProtected(entry.packageName, !protectedNow);
                            entry.status = getString(protectedNow
                                    ? R.string.status_unknown
                                    : R.string.status_safe);
                            if (adapter != null) {
                                adapter.notifyDataSetChanged();
                            }
                        } else {
                            openAppInfo(entry.packageName);
                        }
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void openAppInfo(String packageName) {
        Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + packageName));
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(intent);
    }

    private void requestKill(final AppListAdapter.Entry entry) {
        if (prefs.isProtected(entry.packageName)) {
            toast(getString(R.string.protected_block, entry.label));
            return;
        }
        toast(getString(R.string.preparing));
        executor.execute(new Runnable() {
            @Override
            public void run() {
                Log.d(TAG, "kill start " + entry.packageName
                        + " shizukuAlive=" + Privilege.shizukuAlive()
                        + " shizukuGranted=" + Privilege.shizukuGranted());
                final boolean stopped = Privilege.forceStop(entry.packageName);
                Log.d(TAG, "kill result " + entry.packageName + " stopped=" + stopped);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (stopped) {
                            entry.status = getString(R.string.status_slept);
                            if (adapter != null) {
                                adapter.notifyDataSetChanged();
                            }
                            toast(getString(R.string.stopped, entry.label));
                        } else if (!Privilege.shizukuGranted() && Privilege.shizukuAlive()) {
                            Privilege.requestShizuku();
                            toast(getString(R.string.grant_shizuku_hint));
                        } else {
                            toast(getString(R.string.could_not_stop, entry.label));
                        }
                    }
                });
            }
        });
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }
}
