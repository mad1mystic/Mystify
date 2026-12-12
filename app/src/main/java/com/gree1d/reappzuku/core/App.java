package com.gree1d.reappzuku.core;

import android.app.ActivityManager;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.os.Build;
import android.os.Handler;
import android.os.Process;
import android.os.Looper;
import android.util.LruCache;
import com.google.android.material.color.DynamicColors;

import rikka.shizuku.Shizuku;
import rikka.shizuku.ShizukuProvider;

import com.gree1d.reappzuku.service.SmartLifecycleWorker;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class App extends Application {

    private boolean shizukuProviderProcess;

    private Handler handler;
    private ExecutorService executor;
    private ExecutorService shellExecutor;
    private ShellManager shellManager;
    private LruCache<String, Bitmap> iconCache;
    // SharedPreferences retains listeners weakly: hold this observer for app lifetime.
    private SharedPreferences.OnSharedPreferenceChangeListener appBehaviorChangeListener;

    private static final int ICON_CACHE_MAX_BYTES = 24 * 1024 * 1024;

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);

        shizukuProviderProcess = ProcessTopology.isShizukuProviderProcess(
                getPackageName(), getCurrentProcessName(base));

        // The Shizuku provider lives in its own minimal process. Enable the
        // provider library's built-in binder bridge before providers are created.
        ShizukuProvider.enableMultiProcessSupport(shizukuProviderProcess);
    }

    private static String getCurrentProcessName(Context context) {
        // Prefer the platform's direct process identity API. During the very early
        // attachBaseContext() phase, some OEM process lists can transiently omit
        // the just-created process and would otherwise misclassify :shizuku.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            String processName = Application.getProcessName();
            if (processName != null && !processName.isEmpty()) {
                return processName;
            }
        }

        // API 24-27 fallback.
        int pid = Process.myPid();
        ActivityManager activityManager =
                (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        if (activityManager == null) {
            return null;
        }
        java.util.List<ActivityManager.RunningAppProcessInfo> processes =
                activityManager.getRunningAppProcesses();
        if (processes == null) {
            return null;
        }
        for (ActivityManager.RunningAppProcessInfo process : processes) {
            if (process.pid == pid) {
                return process.processName;
            }
        }
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();

        // Shizuku starts only this provider process while distributing its Binder.
        // Keep it intentionally minimal so the real ReAppzuku application does
        // not initialize merely because Shizuku was started.
        if (shizukuProviderProcess) {
            // Keep the Shizuku provider process tiny. The normal process stores
            // the auto-start policy in the enabled state of this non-exported
            // receiver, avoiding unreliable cross-process SharedPreferences.
            Shizuku.addBinderReceivedListenerSticky(() ->
                    sendBroadcast(new Intent(this, ShizukuWakeReceiver.class)));
            return;
        }

        // Mystify branding: adopt the Karui neon theme once for existing installs.
        MystifyTheme.ensureDefaults(this);

        // Reconcile App Behavior whenever the normal process starts (including
        // upgrades from builds that predate the configurable option).
        BackgroundWorkPolicy.enforceCompatibleBehavior(this);
        // Schedules and Sleep Mode can change continuity while Settings is closed.
        // Keep the Shizuku wake receiver aligned with the effective policy at all times.
        appBehaviorChangeListener = (prefs, key) -> {
            if (BackgroundWorkPolicy.affectsShizukuWakePolicy(key)) {
                BackgroundWorkPolicy.syncShizukuWakeComponent(this);
            }
        };
        getSharedPreferences(PreferenceKeys.PREFERENCES_NAME, Context.MODE_PRIVATE)
                .registerOnSharedPreferenceChangeListener(appBehaviorChangeListener);

        handler = new Handler(Looper.getMainLooper());
        executor = Executors.newSingleThreadExecutor();
        shellExecutor = Executors.newSingleThreadExecutor();
        iconCache = new LruCache<String, Bitmap>(ICON_CACHE_MAX_BYTES) {
            @Override
            protected int sizeOf(String key, Bitmap bitmap) {
                return bitmap.getByteCount();
            }
        };


        // Dynamic (wallpaper) colors would override the explicit Karui palette.
        // Only let the system harmonize the default system-accent theme.
        int currentAccent = getSharedPreferences(PreferenceKeys.PREFERENCES_NAME, Context.MODE_PRIVATE)
                .getInt(PreferenceKeys.KEY_ACCENT, AppConstants.ACCENT_SYSTEM);
        if (currentAccent == AppConstants.ACCENT_SYSTEM) {
            DynamicColors.applyToActivitiesIfAvailable(this);
        }

        // The Binder is delivered to :shizuku. Pull it into the normal process
        // only when ReAppzuku itself is actually launched.
        ShizukuProvider.requestBinderForNonProviderProcess(this);

        shellManager = new ShellManager(this, handler, executor);

        // Materialize the current legacy state once per normal-process start. If legacy settings
        // change later, runtime fingerprint checks ignore stale migration-owned rows immediately;
        // the next process start rebuilds them without ever overriding explicit policies.
        executor.execute(() -> {
            AppPolicyLegacyMigrator.migrateIfNeeded(this);
            NewAppInstallMonitor.start(this);
            NewAppSetupCoordinator.replayPending(this);
            SmartLifecycleWorker.reconcilePeriodic(this);
        });

        // ShellManager owns the application-lifetime Binder/permission/UserService
        // state machine and reacts to Shizuku restarts centrally.
    }

    public ShellManager getShellManager() {
        return shellManager;
    }

    public Handler getSharedHandler() {
        return handler;
    }

    public ExecutorService getSharedExecutor() {
        return executor;
    }

    public ExecutorService getShellExecutor() {
        return shellExecutor;
    }

    public LruCache<String, Bitmap> getIconCache() {
        return iconCache;
    }
}