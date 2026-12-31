package com.mystify.core;

import android.animation.Animator;
import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.Dialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.ChangedPackages;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.view.animation.AccelerateInterpolator;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import rikka.shizuku.Shizuku;

/**
 * Mystify core shell.
 *
 * Phase 4: Settings panel (backend status, double-tap toggle, show-all
 * packages, protected management), statistics placeholder panel, and a
 * custom square Karui options dialog.
 */
public final class MainActivity extends Activity {

    private static final String TAG = "MystifyCore";
    private static final long DOUBLE_TAP_MS = 220L;
    private static final int REQUEST_BACKUP_PROTECTED = 4101;
    private static final int REQUEST_RESTORE_PROTECTED = 4102;
    private static final int MAX_BACKUP_BYTES = 256 * 1024;

    private Prefs prefs;
    private AppListAdapter adapter;
    private List<AppListAdapter.Entry> entries;

    private View appList;
    private View emptyState;
    private View panelSettings;
    private View panelStatistics;
    private TextView backendStatus;
    private TextView btnRequestShizuku;
    private View btnOpenAccessibility;
    private View accessibilityHint;
    private View btnOpenUsage;
    private View btnCheckRoot;
    private TextView protectedCountText;
    private TextView statsSampleText;
    private TextView ramTextView;
    private TextView runningAppsText;
    private View floatingLotus;

    private final Handler floatHandler = new Handler(Looper.getMainLooper());
    private final Handler ramHandler = new Handler(Looper.getMainLooper());
    private boolean ramPollingActive;

    /**
     * Per-app RAM poller: runs only while Mystify is resumed (foreground).
     * Each cycle fetches PSS for running apps on the background executor,
     * applies it, then re-arms after 10 s. onPause stops it completely, so
     * nothing polls in the background (battery).
     */
    private final Runnable ramPoller = new Runnable() {
        @Override
        public void run() {
            if (!ramPollingActive || entries == null) {
                return;
            }
            if ((panelSettings != null && panelSettings.getVisibility() == View.VISIBLE)
                    || (panelStatistics != null
                            && panelStatistics.getVisibility() == View.VISIBLE)) {
                ramHandler.postDelayed(this, 10000L);
                return;
            }
            final List<String> targets = new ArrayList<>();
            for (AppListAdapter.Entry entry : entries) {
                // Running apps, protected (SAFE) apps, and freshly listed apps
                // with no RAM value yet all get measured: a live process gets
                // its PSS, and a package with no process is reported as 0 MB.
                if (entry.running || entry.protectedApp || entry.ramPssKb < 0L) {
                    targets.add(entry.packageName);
                }
            }
            if (targets.isEmpty()) {
                ramHandler.postDelayed(this, 10000L);
                return;
            }
            if (ramInFlight) {
                ramRerun = true;
                return;
            }
            ramInFlight = true;
            final Map<String, List<Integer>> pids = lastPidMap;
            ramExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        Map<String, Long> fetched = Privilege.ramForPackages(
                                MainActivity.this, targets, pids,
                                new Privilege.RamListener() {
                            @Override
                            public void onPackageRam(final String packageName, final long kb) {
                                runOnUiThread(new Runnable() {
                                    @Override
                                    public void run() {
                                        applyRam(packageName, kb);
                                    }
                                });
                            }
                        });
                        if (fetched != null) {
                            final Map<String, Long> zero = new HashMap<>();
                            for (String pkg : targets) {
                                if (!fetched.containsKey(pkg)) {
                                    zero.put(pkg, 0L);
                                }
                            }
                            if (!zero.isEmpty()) {
                                applyRamBatch(zero);
                            }
                        }
                    } finally {
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                ramInFlight = false;
                                boolean rerun = ramRerun;
                                ramRerun = false;
                                if (ramPollingActive) {
                                    ramHandler.removeCallbacks(ramPoller);
                                    ramHandler.postDelayed(ramPoller, rerun ? 0L : 10000L);
                                }
                            }
                        });
                    }
                }
            });
        }
    };

    private void applyRam(String packageName, long kb) {
        if (entries == null) {
            return;
        }
        for (AppListAdapter.Entry entry : entries) {
            if (entry.packageName.equals(packageName) && entry.ramPssKb != kb) {
                entry.ramPssKb = kb;
                if (adapter != null) {
                    adapter.notifyDataSetChanged();
                }
                return;
            }
        }
    }

    private void applyRamBatch(final Map<String, Long> values) {
        if (values == null || values.isEmpty()) {
            return;
        }
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (entries == null) {
                    return;
                }
                boolean changed = false;
                for (AppListAdapter.Entry entry : entries) {
                    Long kb = values.get(entry.packageName);
                    if (kb != null && entry.ramPssKb != kb.longValue()) {
                        entry.ramPssKb = kb.longValue();
                        changed = true;
                    }
                }
                if (changed && adapter != null) {
                    adapter.notifyDataSetChanged();
                }
            }
        });
    }

    private long lastFloatTapMs;
    private boolean gestureExpanded;
    private boolean aboutExpanded;
    private final List<Animator> sparkleAnimators = new ArrayList<>();

    private final Runnable floatSingleTap = new Runnable() {
        @Override
        public void run() {
            lastFloatTapMs = 0L;
            showSettings();
        }
    };

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Handler autoHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final ExecutorService ramExecutor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "mystify-ram");
        thread.setDaemon(true);
        return thread;
    });
    // User-initiated kills/pauses only: never queued behind refresh, icon
    // preload, or RAM dumpsys work (that queue caused multi-second delays
    // when returning to the app after it had been backgrounded).
    private final ExecutorService killExecutor = Executors.newSingleThreadExecutor();
    private boolean autoTickerRunning;

    private final Runnable autoTicker = new Runnable() {
        @Override
        public void run() {
            if (entries == null) {
                autoTickerRunning = false;
                return;
            }
            long now = System.currentTimeMillis();
            boolean any = false;
            boolean changed = false;
            List<AppListAdapter.Entry> expired = null;
            for (AppListAdapter.Entry entry : entries) {
                if (entry.autoSeconds <= 0 || !entry.running || entry.protectedApp) {
                    continue;
                }
                if (entry.autoDeadlineMs == 0L) {
                    entry.autoDeadlineMs = now + entry.autoSeconds * 1000L;
                }
                if (now >= entry.autoDeadlineMs) {
                    entry.autoDeadlineMs = 0L;
                    if (expired == null) {
                        expired = new ArrayList<>();
                    }
                    expired.add(entry);
                } else {
                    any = true;
                    entry.autoRemainingSec =
                            (int) ((entry.autoDeadlineMs - now + 999L) / 1000L);
                    refreshEntryStatus(entry);
                    changed = true;
                }
            }
            if (expired != null) {
                for (AppListAdapter.Entry entry : expired) {
                    autoKill(entry);
                }
            }
            if (changed && adapter != null) {
                adapter.notifyDataSetChanged();
            }
            if (any || expired != null) {
                autoHandler.postDelayed(this, 1000L);
            } else {
                autoTickerRunning = false;
            }
        }
    };

    private long lastTapTime;
    private int lastTapPosition = -1;

    private float swipeDownX;
    private float swipeDownY;
    private int swipePosition = -1;
    private boolean swipeTriggered;
    private long lastDownTime;
    private int lastDownPosition = -1;
    private int suppressClickPosition = -1;
    private long suppressClickTime;
    private long lastFloatDownMs;
    private boolean floatClickSuppressed;

    private Set<String> runningCache;
    private Map<String, Long> lastOpenedCache;
    private volatile Map<String, List<Integer>> lastPidMap;
    private boolean runningLoadStarted;
    private boolean runningLoadPending;
    private boolean pendingScrollTop;
    private boolean loadInProgress;
    private boolean loadPending;
    private int lastChangedSeq = -1;
    private boolean lastSeqReady;
    private boolean rootStartupProbeDone;
    private boolean receiverRegistered;
    private boolean ramInFlight;
    private boolean ramRerun;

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
                    refreshBackendStatus();
                }
            };

    private final BroadcastReceiver packageReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            loadApps();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new Prefs(this);
        setContentView(R.layout.activity_main);
        appList = findViewById(R.id.app_list);
        emptyState = findViewById(R.id.main_list_empty_state);
        panelSettings = findViewById(R.id.panel_settings);
        panelStatistics = findViewById(R.id.panel_statistics);
        backendStatus = findViewById(R.id.backend_status);
        btnRequestShizuku = findViewById(R.id.btn_request_shizuku);
        btnOpenAccessibility = findViewById(R.id.btn_open_accessibility);
        accessibilityHint = findViewById(R.id.accessibility_hint);
        btnOpenUsage = findViewById(R.id.btn_open_usage);
        btnCheckRoot = findViewById(R.id.btn_check_root);
        protectedCountText = findViewById(R.id.protected_count_text);
        statsSampleText = findViewById(R.id.stats_sample_text);
        runningAppsText = findViewById(R.id.running_apps);
        floatingLotus = findViewById(R.id.floating_lotus);
        if (floatingLotus != null) {
            floatingLotus.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    handleFloatingTap();
                }
            });
            floatingLotus.setOnTouchListener(new View.OnTouchListener() {
                @Override
                public boolean onTouch(View v, MotionEvent event) {
                    if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                        long now = SystemClock.uptimeMillis();
                        if (now - lastFloatDownMs < 350L) {
                            floatHandler.removeCallbacks(floatSingleTap);
                            lastFloatTapMs = 0L;
                            lastFloatDownMs = 0L;
                            floatClickSuppressed = true;
                            killAllRunning();
                        } else {
                            lastFloatDownMs = now;
                        }
                    }
                    return false;
                }
            });
        }
        wirePanelNav();
        wireAbout();
        wireSettings();
        bindTelemetry();
        loadApps();
        registerPackageReceiver();
        probeRootIfGranted();
        try {
            Shizuku.addRequestPermissionResultListener(shizukuListener);
        } catch (Throwable ignored) {
            // Shizuku manager not installed; root still works.
        }
    }

    private void registerPackageReceiver() {
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_PACKAGE_ADDED);
        filter.addAction(Intent.ACTION_PACKAGE_REMOVED);
        filter.addAction(Intent.ACTION_PACKAGE_REPLACED);
        filter.addAction(Intent.ACTION_PACKAGE_CHANGED);
        filter.addDataScheme("package");
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(packageReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(packageReceiver, filter);
            }
            receiverRegistered = true;
        } catch (Throwable ignored) {
        }
    }

    private void unregisterPackageReceiver() {
        if (!receiverRegistered) {
            return;
        }
        receiverRegistered = false;
        try {
            unregisterReceiver(packageReceiver);
        } catch (Throwable ignored) {
        }
    }

    private int pollChangedSeq(PackageManager pm) {
        try {
            ChangedPackages changed = pm.getChangedPackages(lastChangedSeq);
            return changed == null ? lastChangedSeq : changed.getSequenceNumber();
        } catch (Throwable t) {
            return lastChangedSeq;
        }
    }

    private Map<String, Long> mergeLastUsed(Map<String, Long> usagestats) {
        Map<String, Long> merged = new HashMap<>();
        Map<String, Long> usage = Privilege.usageRecency(this);
        if (usage != null) {
            merged.putAll(usage);
        }
        Map<String, Long> seen = AccessibilityKillService.recentSnapshot();
        if (seen != null) {
            for (Map.Entry<String, Long> entry : seen.entrySet()) {
                Long previous = merged.get(entry.getKey());
                if (previous == null || entry.getValue() > previous) {
                    merged.put(entry.getKey(), entry.getValue());
                }
            }
        }
        if (usagestats != null) {
            for (Map.Entry<String, Long> entry : usagestats.entrySet()) {
                Long previous = merged.get(entry.getKey());
                if (previous == null || entry.getValue() > previous) {
                    merged.put(entry.getKey(), entry.getValue());
                }
            }
        }
        return merged;
    }

    private void probeRootIfGranted() {
        if (!prefs.isRootGranted() || rootStartupProbeDone
                || Privilege.isAccessibilityEnabled(this)) {
            return;
        }
        rootStartupProbeDone = true;
        Thread thread = new Thread(new Runnable() {
            @Override
            public void run() {
                final boolean root = Privilege.isRootAvailable();
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (root) {
                            prefs.setRootGranted(true);
                            startRunningRefresh(true, false);
                        }
                    }
                });
            }
        }, "mystify-root-probe");
        thread.setDaemon(true);
        thread.start();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Returning from another app (e.g. one just opened): refresh the
        // running snapshot once. No polling while Mystify stays open.
        bindTelemetry();
        if (panelSettings != null && panelSettings.getVisibility() == View.VISIBLE) {
            refreshSettingsUi();
        }
        PackageManager pm = getPackageManager();
        if (!lastSeqReady) {
            try {
                // Initialize the sequence without reloading: the initial list
                // already contains the currently installed packages.
                ChangedPackages changed = pm.getChangedPackages(0);
                if (changed != null) {
                    lastChangedSeq = changed.getSequenceNumber();
                }
            } catch (Throwable ignored) {
            }
            lastSeqReady = true;
        } else {
            int seq = pollChangedSeq(pm);
            if (seq != lastChangedSeq) {
                lastChangedSeq = seq;
                loadApps();
            }
        }
        if (entries == null && !loadInProgress) {
            loadApps();
        }
        Privilege.warmMemService(getApplicationContext());
        startRunningRefresh(true, true);
        startRamPolling();
        startSparkleAnimation();
    }

    @Override
    protected void onPause() {
        stopSparkleAnimation();
        stopRamPolling();
        // Release cached icon bitmaps (~1-2 MB) for the background lifetime.
        if (adapter != null) {
            adapter.clearIconCache();
        }
        super.onPause();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null) {
            return;
        }
        final Uri uri = data.getData();
        if (uri == null) {
            return;
        }
        if (requestCode == REQUEST_BACKUP_PROTECTED) {
            final Set<String> packages = prefs.protectedPackages();
            executor.execute(new Runnable() {
                @Override
                public void run() {
                    boolean ok = false;
                    try (OutputStream out = getContentResolver()
                            .openOutputStream(uri, "wt")) {
                        if (out != null) {
                            out.write(ProtectedBackup.encode(packages)
                                    .getBytes(StandardCharsets.UTF_8));
                            out.flush();
                            ok = true;
                        }
                    } catch (Throwable t) {
                        Log.w(TAG, "protected backup write failed", t);
                    }
                    final boolean saved = ok;
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            toast(getString(saved
                                    ? R.string.backup_saved
                                    : R.string.backup_failed));
                        }
                    });
                }
            });
        } else if (requestCode == REQUEST_RESTORE_PROTECTED) {
            executor.execute(new Runnable() {
                @Override
                public void run() {
                    final Set<String> installed = new LinkedHashSet<>();
                    final int[] skipped = new int[1];
                    try {
                        String text = readProtectedBackup(uri);
                        ProtectedBackup.Parsed parsed = ProtectedBackup.parse(text);
                        skipped[0] = parsed.invalidLines;
                        PackageManager pm = getPackageManager();
                        for (String pkg : parsed.packages) {
                            try {
                                pm.getApplicationInfo(pkg, 0);
                                installed.add(pkg);
                            } catch (PackageManager.NameNotFoundException missing) {
                                skipped[0]++;
                            }
                        }
                    } catch (Throwable t) {
                        Log.w(TAG, "protected restore read failed", t);
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                toast(getString(R.string.restore_failed));
                            }
                        });
                        return;
                    }
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (installed.isEmpty()) {
                                toast(getString(R.string.restore_none, skipped[0]));
                                return;
                            }
                            int added = prefs.mergeProtected(installed);
                            int already = installed.size() - added;
                            refreshProtectedCount();
                            loadApps();
                            toast(getString(R.string.restore_result,
                                    added, already, skipped[0]));
                        }
                    });
                }
            });
        }
    }

    private String readProtectedBackup(Uri uri) throws IOException {
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) {
                throw new IOException("No input stream");
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int total = 0;
            int read;
            while ((read = in.read(buffer)) != -1) {
                total += read;
                if (total > MAX_BACKUP_BYTES) {
                    throw new IOException("Backup file too large");
                }
                out.write(buffer, 0, read);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_UI_HIDDEN && adapter != null) {
            adapter.clearIconCache();
        }
    }

    private void startRamPolling() {
        if (!ramPollingActive) {
            ramPollingActive = true;
            ramHandler.post(ramPoller);
        }
    }

    /**
     * Looping sparkle rise from the header lotus (foreground only: started
     * in onResume, cancelled in onPause so it costs no background battery).
     * Three tiny views, alpha+translation only, hardware accelerated.
     */
    private void startSparkleAnimation() {
        stopSparkleAnimation();
        float travelPx = -20f * getResources().getDisplayMetrics().density;
        int[] ids = {R.id.sparkle_1, R.id.sparkle_2, R.id.sparkle_3};
        int[] delays = {0, 450, 900};
        long[] durations = {1600L, 1900L, 2200L};
        for (int i = 0; i < ids.length; i++) {
            View spark = findViewById(ids[i]);
            if (spark == null) {
                continue;
            }
            spark.setAlpha(0f);
            spark.setTranslationY(0f);
            ObjectAnimator rise = ObjectAnimator.ofFloat(spark, "translationY", 0f, travelPx);
            ObjectAnimator fade = ObjectAnimator.ofFloat(spark, "alpha", 0f, 1f, 0f);
            rise.setDuration(durations[i]);
            fade.setDuration(durations[i]);
            rise.setStartDelay(delays[i]);
            fade.setStartDelay(delays[i]);
            rise.setRepeatCount(ValueAnimator.INFINITE);
            fade.setRepeatCount(ValueAnimator.INFINITE);
            rise.setRepeatMode(ValueAnimator.RESTART);
            fade.setRepeatMode(ValueAnimator.RESTART);
            rise.setInterpolator(new AccelerateInterpolator());
            fade.setInterpolator(new AccelerateInterpolator());
            AnimatorSet set = new AnimatorSet();
            set.playTogether(rise, fade);
            set.start();
            sparkleAnimators.add(set);
        }
    }

    private void stopSparkleAnimation() {
        for (Animator animator : sparkleAnimators) {
            animator.cancel();
        }
        sparkleAnimators.clear();
    }

    private void stopRamPolling() {
        ramPollingActive = false;
        ramHandler.removeCallbacks(ramPoller);
    }

    @Override
    protected void onDestroy() {
        if (currentDialog != null && currentDialog.isShowing()) {
            currentDialog.dismiss();
        }
        currentDialog = null;
        handler.removeCallbacksAndMessages(null);
        autoHandler.removeCallbacksAndMessages(null);
        floatHandler.removeCallbacksAndMessages(null);
        ramHandler.removeCallbacks(ramPoller);
        executor.shutdownNow();
        killExecutor.shutdownNow();
        ramExecutor.shutdownNow();
        unregisterPackageReceiver();
        try {
            Shizuku.removeRequestPermissionResultListener(shizukuListener);
        } catch (Throwable ignored) {
        }
        super.onDestroy();
    }

    private void wirePanelNav() {
        View toMain = findViewById(R.id.btn_settings_main);
        View toStatistics = findViewById(R.id.btn_settings_statistics);
        View backToSettings = findViewById(R.id.btn_stats_back);
        if (toMain != null) {
            toMain.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showMain();
                }
            });
        }
        if (toStatistics != null) {
            toStatistics.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showStatistics();
                }
            });
        }
        if (backToSettings != null) {
            backToSettings.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showSettings();
                }
            });
        }
        final View gestureHeader = findViewById(R.id.gesture_header);
        final View gestureBody = findViewById(R.id.gesture_body);
        final TextView gestureChevron = findViewById(R.id.gesture_chevron);
        if (gestureHeader != null && gestureBody != null) {
            gestureHeader.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    gestureExpanded = !gestureExpanded;
                    gestureBody.setVisibility(gestureExpanded ? View.VISIBLE : View.GONE);
                    if (gestureChevron != null) {
                        gestureChevron.animate()
                                .rotation(gestureExpanded ? 90f : 0f)
                                .setDuration(180L)
                                .start();
                    }
                    if (gestureExpanded) {
                        fadeIn(gestureBody);
                    }
                }
            });
        }
    }

    /** Back navigation between panels: Statistics -> Settings -> Main.
     *  Returns true when the back press was consumed. */
    private boolean handleBackNavigation() {
        if (panelStatistics != null && panelStatistics.getVisibility() == View.VISIBLE) {
            showSettings();
            return true;
        }
        if (panelSettings != null && panelSettings.getVisibility() == View.VISIBLE) {
            showMain();
            return true;
        }
        return false;
    }

    @SuppressWarnings("deprecation")
    @Override
    public void onBackPressed() {
        // The framework dispatcher class is not in the public SDK, so the
        // legacy callback is the framework-only path. It is invoked for
        // button and gesture back when no dispatcher callback is registered
        // (the default callback forwards here for compatibility).
        if (!handleBackNavigation()) {
            super.onBackPressed();
        }
    }

    private void wireAbout() {
        final View header = findViewById(R.id.about_header);
        final View body = findViewById(R.id.about_body);
        final TextView chevron = findViewById(R.id.about_chevron);
        if (header != null && body != null) {
            header.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    aboutExpanded = !aboutExpanded;
                    body.setVisibility(aboutExpanded ? View.VISIBLE : View.GONE);
                    if (chevron != null) {
                        chevron.animate()
                                .rotation(aboutExpanded ? 90f : 0f)
                                .setDuration(180L)
                                .start();
                    }
                    if (aboutExpanded) {
                        fadeIn(body);
                    }
                }
            });
        }
        wireAboutLink(R.id.about_our_repo, "https://github.com/mad1mystic/Mystify");
        wireAboutLink(R.id.about_ktask_link, "https://github.com/ceejvfx/ktask");
        wireAboutLink(R.id.about_karui_link, "https://github.com/ronynn/karui");

        TextView version = findViewById(R.id.about_version_text);
        if (version != null) {
            try {
                PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
                long code = Build.VERSION.SDK_INT >= 28
                        ? info.getLongVersionCode()
                        : info.versionCode;
                version.setText(getString(R.string.about_version_format,
                        info.versionName, code));
            } catch (Exception ignored) {
                // Layout placeholder stays.
            }
        }
        TextView changelog = findViewById(R.id.about_changelog_text);
        if (changelog != null) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < Changelog.ENTRIES.size(); i++) {
                if (i > 0) {
                    sb.append('\n');
                }
                sb.append(Changelog.ENTRIES.get(i));
            }
            changelog.setText(sb.toString());
        }
    }

    private void wireAboutLink(int viewId, final String url) {
        View link = findViewById(viewId);
        if (link != null) {
            link.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                    } catch (Throwable t) {
                        toast(getString(R.string.open_link_failed));
                    }
                }
            });
        }
    }

    private void showMain() {
        panelSettings.setVisibility(View.GONE);
        panelStatistics.setVisibility(View.GONE);
        if (floatingLotus != null) {
            floatingLotus.setVisibility(View.VISIBLE);
        }
        showMainList();
        fadeIn(appList);
        fadeIn(emptyState);
        if (ramPollingActive) {
            ramHandler.removeCallbacks(ramPoller);
            ramHandler.post(ramPoller);
        }
    }

    private void showSettings() {
        panelSettings.setVisibility(View.VISIBLE);
        panelStatistics.setVisibility(View.GONE);
        appList.setVisibility(View.GONE);
        emptyState.setVisibility(View.GONE);
        if (floatingLotus != null) {
            floatingLotus.setVisibility(View.GONE);
        }
        fadeIn(panelSettings);
        refreshSettingsUi();
    }

    private void showStatistics() {
        panelStatistics.setVisibility(View.VISIBLE);
        panelSettings.setVisibility(View.GONE);
        appList.setVisibility(View.GONE);
        emptyState.setVisibility(View.GONE);
        if (floatingLotus != null) {
            floatingLotus.setVisibility(View.GONE);
        }
        fadeIn(panelStatistics);
        updateStatsSample();
    }

    /** One-shot 180ms alpha fade for panel switches. No idle animation. */
    private void fadeIn(View view) {
        if (view == null) {
            return;
        }
        view.setAlpha(0f);
        view.animate().alpha(1f).setDuration(180L).start();
    }

    private void handleFloatingTap() {
        if (floatClickSuppressed) {
            floatClickSuppressed = false;
            return;
        }
        long now = SystemClock.uptimeMillis();
        if (now - lastFloatTapMs < DOUBLE_TAP_MS) {
            floatHandler.removeCallbacks(floatSingleTap);
            lastFloatTapMs = 0L;
            killAllRunning();
            return;
        }
        lastFloatTapMs = now;
        floatHandler.postDelayed(floatSingleTap, DOUBLE_TAP_MS);
    }

    /** Double-tap on the floating lotus: force-close every running app
     *  except protected ones, on the background executor. */
    private void killAllRunning() {
        final List<AppListAdapter.Entry> targets = new ArrayList<>();
        if (entries != null) {
            for (AppListAdapter.Entry entry : entries) {
                if (entry.running && !entry.protectedApp) {
                    targets.add(entry);
                }
            }
        }
        if (targets.isEmpty()) {
            toast(getString(R.string.no_running_toast));
            return;
        }
        toast(getString(R.string.preparing));
        killExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final List<AppListAdapter.Entry> stopped = new ArrayList<>();
                for (AppListAdapter.Entry entry : targets) {
                    if (Privilege.forceStop(MainActivity.this, entry.packageName)) {
                        stopped.add(entry);
                    }
                }
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        long now = System.currentTimeMillis();
                        for (AppListAdapter.Entry entry : stopped) {
                            entry.slept = true;
                            entry.sleptAtMs = now;
                            entry.running = false;
                            entry.ramPssKb = 0L;
                            entry.autoDeadlineMs = 0L;
                            refreshEntryStatus(entry);
                        }
                        sortEntries();
                        if (adapter != null) {
                            adapter.notifyDataSetChanged();
                        }
                        updateCounts();
                        toast(stopped.isEmpty()
                                ? getString(R.string.close_all_failed)
                                : getString(R.string.all_closed_toast, stopped.size()));
                    }
                });
            }
        });
    }

    private void showMainList() {
        boolean empty = entries == null || entries.isEmpty();
        appList.setVisibility(empty ? View.GONE : View.VISIBLE);
        emptyState.setVisibility(empty ? View.VISIBLE : View.GONE);
    }

    private void updateStatsSample() {
        if (statsSampleText == null) {
            return;
        }
        String ram = ramTextView == null ? "" : String.valueOf(ramTextView.getText());
        int total = entries == null ? 0 : entries.size();
        statsSampleText.setText(
                getString(R.string.running_total, countRunning(), total) + "\n" + ram);
    }

    private void wireSettings() {
        final Switch doubleTap = findViewById(R.id.switch_double_tap);
        final Switch showAll = findViewById(R.id.switch_show_all);
        if (doubleTap != null) {
            doubleTap.setChecked(prefs.isDoubleTapKill());
            doubleTap.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                @Override
                public void onCheckedChanged(CompoundButton button, boolean checked) {
                    prefs.setDoubleTapKill(checked);
                }
            });
        }
        if (showAll != null) {
            showAll.setChecked(prefs.isShowAllPackages());
            showAll.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                @Override
                public void onCheckedChanged(CompoundButton button, boolean checked) {
                    prefs.setShowAllPackages(checked);
                    loadApps();
                }
            });
        }

        if (btnRequestShizuku != null) {
            btnRequestShizuku.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Privilege.requestShizuku();
                }
            });
        }

        if (btnOpenAccessibility != null) {
            btnOpenAccessibility.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    try {
                        startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                    } catch (Throwable t) {
                        toast(getString(R.string.open_settings_failed));
                    }
                }
            });
        }

        if (btnOpenUsage != null) {
            btnOpenUsage.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    try {
                        startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));
                    } catch (Throwable t) {
                        toast(getString(R.string.open_settings_failed));
                    }
                }
            });
        }

        View checkRoot = findViewById(R.id.btn_check_root);
        if (checkRoot != null) {
            checkRoot.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    executor.execute(new Runnable() {
                        @Override
                        public void run() {
                            final boolean root = Privilege.isRootAvailable();
                            if (root) {
                                prefs.setRootGranted(true);
                            }
                            runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    refreshBackendStatus();
                                    toast(getString(root
                                            ? R.string.backend_root_yes
                                            : R.string.backend_root_no));
                                    if (root) {
                                        startRunningRefresh(true, false);
                                    }
                                }
                            });
                        }
                    });
                }
            });
        }

        View backupProtected = findViewById(R.id.btn_backup_protected);
        if (backupProtected != null) {
            backupProtected.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    // Always available: restore must work on a fresh install
                    // where the protected list is empty.
                    showBackupProtectedDialog();
                }
            });
        }
        refreshProtectedCount();
    }

    private void refreshSettingsUi() {
        refreshBackendStatus();
        refreshProtectedCount();
    }

    private void refreshProtectedCount() {
        if (protectedCountText != null) {
            protectedCountText.setText(
                    getString(R.string.protected_count, prefs.protectedCount()));
        }
    }

    private void refreshBackendStatus() {
        if (backendStatus == null) {
            return;
        }
        boolean alive = Privilege.shizukuAlive();
        boolean granted = alive && Privilege.shizukuGranted();
        String shizuku = granted
                ? getString(R.string.backend_shizuku_granted)
                : alive
                        ? getString(R.string.backend_shizuku_needed)
                        : getString(R.string.backend_shizuku_off);
        int root = Privilege.rootState();
        String rootText = root == 1
                ? getString(R.string.backend_root_yes)
                : root == 0
                        ? getString(R.string.backend_root_no)
                        : getString(R.string.backend_root_unknown);
        boolean accessibility = Privilege.isAccessibilityEnabled(this);
        boolean usageAccess = Privilege.hasUsageAccess(this);
        backendStatus.setText(shizuku + "\n" + rootText + "\n" + getString(accessibility
                ? R.string.backend_a11y_yes
                : R.string.backend_a11y_no) + "\n" + getString(usageAccess
                ? R.string.backend_usage_yes
                : R.string.backend_usage_no));
        // When Accessibility is the chosen backend, never surface Shizuku
        // or root permission prompts/buttons (user directive, hotfix).
        if (btnRequestShizuku != null) {
            btnRequestShizuku.setVisibility(
                    alive && !granted && !accessibility ? View.VISIBLE : View.GONE);
        }
        if (btnCheckRoot != null) {
            btnCheckRoot.setVisibility(accessibility ? View.GONE : View.VISIBLE);
        }
        if (btnOpenAccessibility != null) {
            btnOpenAccessibility.setVisibility(
                    accessibility ? View.GONE : View.VISIBLE);
        }
        if (accessibilityHint != null) {
            accessibilityHint.setVisibility(
                    accessibility ? View.GONE : View.VISIBLE);
        }
        if (btnOpenUsage != null) {
            btnOpenUsage.setVisibility(usageAccess ? View.GONE : View.VISIBLE);
        }
    }

    private void bindTelemetry() {
        ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        TextView ramText = findViewById(R.id.ram_usage_text);
        ramTextView = ramText;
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
        // PackageManager queries stay off the UI thread; the list appears
        // when the snapshot lands (no spinner, per core rules).
        if (loadInProgress) {
            loadPending = true;
            return;
        }
        loadInProgress = true;
        executor.execute(new Runnable() {
            @Override
            public void run() {
                final List<AppListAdapter.Entry> built = buildEntries();
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        applyLoadedEntries(built);
                        loadInProgress = false;
                        if (loadPending) {
                            loadPending = false;
                            loadApps();
                        }
                    }
                });
            }
        });
    }

    private List<AppListAdapter.Entry> buildEntries() {
        PackageManager pm = getPackageManager();
        String self = getPackageName();
        List<AppListAdapter.Entry> built = new ArrayList<>();

        if (prefs.isShowAllPackages()) {
            // Exhaustive mode: every installed package (heavier, opt-in).
            for (ApplicationInfo info : pm.getInstalledApplications(0)) {
                if ((info.flags & ApplicationInfo.FLAG_INSTALLED) == 0
                        || self.equals(info.packageName)) {
                    continue;
                }
                addEntry(built, pm, info);
            }
        } else {
            // Default fast path: resolve launchers directly instead of
            // materialising every installed package on the device.
            Map<String, ApplicationInfo> byPackage = new java.util.LinkedHashMap<>();
            Intent launcher = new Intent(Intent.ACTION_MAIN);
            launcher.addCategory(Intent.CATEGORY_LAUNCHER);
            for (ResolveInfo resolved : pm.queryIntentActivities(launcher, PackageManager.MATCH_ALL)) {
                if (resolved.activityInfo == null
                        || resolved.activityInfo.applicationInfo == null) {
                    continue;
                }
                ApplicationInfo info = resolved.activityInfo.applicationInfo;
                if (self.equals(info.packageName)
                        || (info.flags & ApplicationInfo.FLAG_INSTALLED) == 0) {
                    continue;
                }
                byPackage.putIfAbsent(info.packageName, info);
            }
            for (ApplicationInfo info : byPackage.values()) {
                addEntry(built, pm, info);
            }
        }

        sortEntries(built);
        return built;
    }

    private void addEntry(List<AppListAdapter.Entry> built, PackageManager pm,
            ApplicationInfo info) {
        CharSequence label = info.loadLabel(pm);
        String name = label == null ? info.packageName : label.toString();
        if (name.length() == 0) {
            name = info.packageName;
        }
        AppListAdapter.Entry entry = new AppListAdapter.Entry(
                name, info.packageName, info, getString(R.string.status_unknown));
        entry.protectedApp = prefs.isProtected(info.packageName);
        entry.paused = prefs.isPaused(info.packageName);
        entry.autoSeconds = prefs.getAutoSeconds(info.packageName);
        entry.lastOpenedMs = lastOpenedCache == null
                ? 0L
                : lastOpenedCache.getOrDefault(info.packageName, 0L);
        entry.stopped = (info.flags & ApplicationInfo.FLAG_STOPPED) != 0;
        entry.running = !entry.stopped && runningCache != null
                && runningCache.contains(info.packageName);
        if (entry.stopped && !entry.running && entry.lastOpenedMs > 0L) {
            entry.slept = true;
            entry.sleptAtMs = entry.lastOpenedMs;
        }
        refreshEntryStatus(entry);
        built.add(entry);
    }

    private void applyLoadedEntries(List<AppListAdapter.Entry> built) {
        // Carry per-package runtime state across the rebuild so a reload does
        // not clear RAM, force-stop, or auto-kill deadlines.
        Map<String, AppListAdapter.Entry> previous = new HashMap<>();
        if (entries != null) {
            for (AppListAdapter.Entry entry : entries) {
                previous.put(entry.packageName, entry);
            }
        }
        for (AppListAdapter.Entry entry : built) {
            AppListAdapter.Entry old = previous.get(entry.packageName);
            if (old != null) {
                entry.ramPssKb = old.ramPssKb;
                entry.running = old.running;
                entry.lastOpenedMs = old.lastOpenedMs;
                entry.slept = old.slept;
                entry.sleptAtMs = old.sleptAtMs;
                entry.autoDeadlineMs = old.autoDeadlineMs;
                if (entry.stopped && (old.running || entry.slept
                        || entry.lastOpenedMs > 0L)) {
                    if (!entry.slept) {
                        entry.slept = true;
                        entry.sleptAtMs = System.currentTimeMillis();
                    }
                    entry.running = false;
                    entry.ramPssKb = 0L;
                    entry.autoDeadlineMs = 0L;
                }
                refreshEntryStatus(entry);
            }
        }
        entries = built;

        ListView list = findViewById(R.id.app_list);
        TextView empty = findViewById(R.id.main_list_empty_state);

        adapter = new AppListAdapter(this, entries);
        list.setAdapter(adapter);
        if (ramPollingActive) {
            ramHandler.removeCallbacks(ramPoller);
            ramHandler.post(ramPoller);
        }
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                handleRowTap(position);
            }
        });
        list.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                ListView lv = (ListView) v;
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    swipeDownX = event.getX();
                    swipeDownY = event.getY();
                    swipePosition = lv.pointToPosition((int) event.getX(), (int) event.getY());
                    swipeTriggered = false;
                    // Reliable double-tap: detect on the second DOWN (within
                    // 350 ms of the first DOWN), before the menu appears.
                    // The trailing click is suppressed in handleRowTap.
                    long nowDown = SystemClock.uptimeMillis();
                    if (prefs.isDoubleTapKill() && adapter != null && entries != null
                            && swipePosition != ListView.INVALID_POSITION
                            && swipePosition == lastDownPosition
                            && nowDown - lastDownTime < 350L
                            && swipePosition >= 0 && swipePosition < entries.size()) {
                        handler.removeCallbacksAndMessages(null);
                        lastTapPosition = -1;
                        lastTapTime = 0L;
                        lastDownPosition = -1;
                        lastDownTime = 0L;
                        suppressClickPosition = swipePosition;
                        suppressClickTime = nowDown;
                        requestKill(adapter.getItem(swipePosition));
                    } else {
                        lastDownPosition = swipePosition;
                        lastDownTime = nowDown;
                    }
                } else if (action == MotionEvent.ACTION_MOVE && !swipeTriggered
                        && swipePosition != ListView.INVALID_POSITION
                        && entries != null
                        && swipePosition >= 0 && swipePosition < entries.size()) {
                    float dx = event.getX() - swipeDownX;
                    float dy = event.getY() - swipeDownY;
                    float thresholdPx = 80f * getResources().getDisplayMetrics().density;
                    if (dx < -thresholdPx && Math.abs(dy) < Math.abs(dx) / 2f) {
                        swipeTriggered = true;
                        togglePause(adapter.getItem(swipePosition));
                    }
                } else if (action == MotionEvent.ACTION_UP
                        || action == MotionEvent.ACTION_CANCEL) {
                    swipePosition = -1;
                    swipeTriggered = false;
                }
                // Never consume: ListView scrolling/taps keep working.
                return false;
            }
        });

        boolean panelVisible = (panelSettings != null
                        && panelSettings.getVisibility() == View.VISIBLE)
                || (panelStatistics != null
                        && panelStatistics.getVisibility() == View.VISIBLE);
        if (panelVisible) {
            list.setVisibility(View.GONE);
            empty.setVisibility(View.GONE);
        } else {
            boolean isEmpty = entries.isEmpty();
            list.setVisibility(isEmpty ? View.GONE : View.VISIBLE);
            empty.setVisibility(isEmpty ? View.VISIBLE : View.GONE);
        }
        updateCounts();
        startRunningRefresh(true, false);
        if (ramPollingActive) {
            ramHandler.removeCallbacks(ramPoller);
            ramHandler.post(ramPoller);
        }
    }

    private int countRunning() {
        int running = 0;
        if (entries != null) {
            for (AppListAdapter.Entry entry : entries) {
                if (entry.running) {
                    running++;
                }
            }
        }
        return running;
    }

    /** First telemetry block: running/total within the current list scope
     *  (launchable user apps, or every package when Show system is on). */
    private void updateCounts() {
        if (runningAppsText == null) {
            return;
        }
        int total = entries == null ? 0 : entries.size();
        runningAppsText.setText(getString(R.string.running_total, countRunning(), total));
    }

    /**
     * Row order: running first (most recently opened first), protected
     * below them, recently force-stopped below protected (most recent
     * stop first), the rest last. Alphabetical within the other groups
     * and as tie-break when no time is known.
     */
    private void sortEntries() {
        if (entries != null) {
            sortEntries(entries);
        }
    }

    private void sortEntries(List<AppListAdapter.Entry> list) {
        if (list == null) {
            return;
        }
        List<AppOrder.App> apps = new ArrayList<>(list.size());
        for (AppListAdapter.Entry entry : list) {
            apps.add(new AppOrder.App(entry.label, entry.packageName, entry.protectedApp,
                    entry.running, entry.slept, entry.sleptAtMs,
                    entry.lastOpenedMs));
        }
        Collections.sort(apps, AppOrder.COMPARATOR);
        Map<String, AppListAdapter.Entry> byPackage = new HashMap<>(list.size());
        for (AppListAdapter.Entry entry : list) {
            byPackage.put(entry.packageName, entry);
        }
        List<AppListAdapter.Entry> sorted = new ArrayList<>(apps.size());
        for (AppOrder.App app : apps) {
            AppListAdapter.Entry entry = byPackage.get(app.packageName);
            if (entry != null) {
                sorted.add(entry);
            }
        }
        list.clear();
        list.addAll(sorted);
    }

    private void refreshEntryStatus(AppListAdapter.Entry entry) {
        if (entry.protectedApp) {
            // Keep protected apps in the SAFE section, but still show why:
            // a running/stopped protected app is not indistinguishable from
            // an idle one.
            if (entry.running) {
                entry.status = getString(R.string.status_safe)
                        + " \u00b7 " + getString(R.string.status_running);
            } else if (entry.slept) {
                entry.status = getString(R.string.status_safe)
                        + " \u00b7 " + getString(R.string.status_slept);
            } else {
                entry.status = getString(R.string.status_safe);
            }
        } else if (entry.running && entry.autoSeconds > 0) {
            long remaining;
            if (entry.autoDeadlineMs > 0L) {
                remaining = Math.max(0L,
                        (entry.autoDeadlineMs - System.currentTimeMillis() + 999L) / 1000L);
            } else {
                remaining = entry.autoSeconds;
            }
            entry.status = getString(R.string.status_auto) + " " + remaining + "s";
        } else if (entry.running) {
            entry.status = getString(R.string.status_running);
        } else if (entry.slept) {
            entry.status = getString(R.string.status_slept);
        } else if (entry.autoSeconds > 0) {
            entry.status = getString(R.string.status_auto);
        } else {
            entry.status = getString(R.string.status_unknown);
        }
    }

    private void startAutoTicker() {
        if (!autoTickerRunning) {
            autoTickerRunning = true;
            autoHandler.postDelayed(autoTicker, 1000L);
        }
    }

    private void autoKill(final AppListAdapter.Entry entry) {
        killExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final boolean stopped = Privilege.forceStop(MainActivity.this, entry.packageName);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (stopped) {
                            entry.slept = true;
                            entry.sleptAtMs = System.currentTimeMillis();
                            entry.running = false;
                            entry.ramPssKb = 0L;
                            entry.autoDeadlineMs = 0L;
                            refreshEntryStatus(entry);
                            sortEntries();
                            if (adapter != null) {
                                adapter.notifyDataSetChanged();
                            }
                            updateCounts();
                            toast(getString(R.string.auto_stopped, entry.label));
                        } else {
                            toast(getString(R.string.could_not_stop, entry.label));
                        }
                    }
                });
            }
        });
    }

    /**
     * Running-state refresh via Shizuku/root `ps` on the background
     * executor. The list is shown immediately; this only re-sorts it once
     * the result lands. Never prompts for permission by itself. Runs once
     * at load and again on each resume (throttled to 3 s), so apps opened
     * after Mystify loaded still show up as RUNNING when you come back.
     */
    private void startRunningRefresh() {
        startRunningRefresh(false, false);
    }

    private void startRunningRefresh(boolean force, final boolean scrollTop) {
        if (runningLoadStarted) {
            if (force) {
                runningLoadPending = true;
            }
            if (scrollTop) {
                pendingScrollTop = true;
            }
            return;
        }
        runningLoadStarted = true;
        final boolean scroll = scrollTop;
        final long startedAt = System.currentTimeMillis();
        final List<String> refreshPackages = new ArrayList<>();
        if (entries != null) {
            for (AppListAdapter.Entry entry : entries) {
                refreshPackages.add(entry.packageName);
            }
        }
        executor.execute(new Runnable() {
            @Override
            public void run() {
                final Privilege.RunningSnapshot snapshot = Privilege.runningSnapshot();
                Set<String> running = snapshot == null ? null : snapshot.packages;
                final boolean fromPs = snapshot != null;
                lastPidMap = snapshot == null ? null : snapshot.pids;
                final Map<String, Boolean> stoppedFlags =
                        fetchStoppedFlags(refreshPackages);
                // With a live ps list, running flags don't depend on
                // usagestats: show them and start the RAM poll immediately,
                // then merge last-used times off the critical path. Without
                // ps (e.g. accessibility-only) usagestats is the signal.
                Map<String, Long> usagestats = fromPs ? null : Privilege.lastOpenedPackages();
                final Map<String, Long> opened = mergeLastUsed(usagestats);
                if (running == null) {
                    if (opened.isEmpty()) {
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                finishRunningRefresh(scroll);
                            }
                        });
                        return;
                    }
                    long cutoff = System.currentTimeMillis() - 30L * 60L * 1000L;
                    Set<String> recent = new HashSet<>();
                    for (Map.Entry<String, Long> e : opened.entrySet()) {
                        if (e.getValue() >= cutoff) {
                            recent.add(e.getKey());
                        }
                    }
                    running = recent;
                }
                runningCache = running;
                lastOpenedCache = opened;
                final Set<String> runningFinal = running;
                final Map<String, Long> openedFinal = opened;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (entries == null) {
                            runningLoadStarted = false;
                            return;
                        }
                        long now = System.currentTimeMillis();
                        for (AppListAdapter.Entry entry : entries) {
                            if (openedFinal != null) {
                                entry.lastOpenedMs = openedFinal.getOrDefault(
                                        entry.packageName, 0L);
                            }
                            Boolean stoppedFlag = stoppedFlags == null
                                    ? null : stoppedFlags.get(entry.packageName);
                            boolean stopped = stoppedFlag != null && stoppedFlag;
                            entry.stopped = stopped;
                            boolean seen = runningFinal.contains(entry.packageName);
                            if (stopped && !fromPs) {
                                // Usage history can still name an app that the
                                // user force-stopped from system Settings.
                                seen = false;
                            }
                            boolean wasRunning = entry.running;
                            entry.running = RunState.running(
                                    seen, fromPs,
                                    entry.slept, entry.sleptAtMs, entry.lastOpenedMs,
                                    startedAt);
                            if (entry.running) {
                                entry.slept = false;
                                if (entry.autoSeconds > 0 && entry.autoDeadlineMs == 0L
                                        && !entry.protectedApp) {
                                    entry.autoDeadlineMs = now
                                            + entry.autoSeconds * 1000L;
                                    entry.autoRemainingSec = entry.autoSeconds;
                                }
                            } else {
                                entry.autoDeadlineMs = 0L;
                                if ((fromPs && wasRunning)
                                        || (stopped && entry.ramPssKb > 0L)) {
                                    entry.ramPssKb = 0L;
                                }
                                if (stopped && (entry.lastOpenedMs > 0L
                                        || entry.slept || wasRunning)) {
                                    if (!entry.slept) {
                                        entry.slept = true;
                                        entry.sleptAtMs = now;
                                    }
                                }
                            }
                        }
                        for (AppListAdapter.Entry entry : entries) {
                            refreshEntryStatus(entry);
                        }
                        sortEntries();
                        if (adapter != null) {
                            adapter.notifyDataSetChanged();
                        }
                        updateCounts();
                        startAutoTicker();
                        if (ramPollingActive) {
                            ramHandler.removeCallbacks(ramPoller);
                            ramHandler.post(ramPoller);
                        }
                        finishRunningRefresh(scroll);
                    }
                });
                if (fromPs) {
                    Thread openedThread = new Thread(new Runnable() {
                        @Override
                        public void run() {
                            final Map<String, Long> later = mergeLastUsed(
                                    Privilege.lastOpenedPackages());
                            lastOpenedCache = later;
                            runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    if (entries == null) {
                                        return;
                                    }
                                    for (AppListAdapter.Entry entry : entries) {
                                        entry.lastOpenedMs = later.getOrDefault(
                                                entry.packageName, 0L);
                                    }
                                    sortEntries();
                                    if (adapter != null) {
                                        adapter.notifyDataSetChanged();
                                    }
                                }
                            });
                        }
                    }, "mystify-opened");
                    openedThread.setDaemon(true);
                    openedThread.start();
                }
            }
        });
    }

    private Map<String, Boolean> fetchStoppedFlags(List<String> packages) {
        Map<String, Boolean> result = new HashMap<>();
        PackageManager pm = getPackageManager();
        for (String pkg : packages) {
            try {
                ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
                result.put(pkg, (info.flags & ApplicationInfo.FLAG_STOPPED) != 0);
            } catch (Throwable t) {
                result.put(pkg, false);
            }
        }
        return result;
    }

    private void finishRunningRefresh(boolean scroll) {
        runningLoadStarted = false;
        if (runningLoadPending || pendingScrollTop) {
            boolean nextScroll = pendingScrollTop;
            pendingScrollTop = false;
            runningLoadPending = false;
            startRunningRefresh(true, nextScroll);
        } else if (scroll && appList instanceof ListView) {
            ((ListView) appList).setSelection(0);
        }
    }

    /** Swipe-left on a running row toggles its background pause (AppOps). */
    private void togglePause(final AppListAdapter.Entry entry) {
        if (entry == null || !entry.running) {
            toast(getString(R.string.pause_only_running));
            return;
        }
        if (entry.protectedApp) {
            toast(getString(R.string.protected_block, entry.label));
            return;
        }
        final boolean target = !entry.paused;
        toast(getString(R.string.preparing));
        killExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final boolean ok = Privilege.setBackgroundPaused(
                        MainActivity.this, entry.packageName, target);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (ok) {
                            entry.paused = target;
                            prefs.setPaused(entry.packageName, target);
                            if (adapter != null) {
                                adapter.notifyDataSetChanged();
                            }
                            toast(getString(target
                                    ? R.string.paused_toast
                                    : R.string.resumed_toast, entry.label));
                        } else {
                            toast(getString(R.string.pause_failed));
                        }
                    }
                });
            }
        });
    }

    private void handleRowTap(int position) {
        if (position == suppressClickPosition
                && SystemClock.uptimeMillis() - suppressClickTime < 600L) {
            suppressClickPosition = -1;
            lastTapPosition = -1;
            lastTapTime = 0L;
            return;
        }
        if (!prefs.isDoubleTapKill()) {
            showOptions(adapter.getItem(position));
            return;
        }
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

        View content = LayoutInflater.from(this).inflate(R.layout.dialog_options, null);
        TextView title = content.findViewById(R.id.dialog_title);
        TextView subtitle = content.findViewById(R.id.dialog_subtitle);
        TextView protectRow = content.findViewById(R.id.opt_protect);
        TextView autoRow = content.findViewById(R.id.opt_auto);
        title.setText(entry.label);
        subtitle.setText(entry.packageName);
        protectRow.setText(getString(protectedNow
                ? R.string.action_unprotect
                : R.string.action_protect));
        int autoNow = prefs.getAutoSeconds(entry.packageName);
        autoRow.setText(autoNow > 0
                ? getString(R.string.action_auto_set, autoNow)
                : getString(R.string.action_auto));

        final Dialog dialog = new Dialog(this);
        prepareKaruiDialog(dialog, content);

        autoRow.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dialog.dismiss();
                showAutoDialog(entry);
            }
        });
        content.findViewById(R.id.opt_force_stop).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dialog.dismiss();
                requestKill(entry);
            }
        });
        protectRow.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dialog.dismiss();
                prefs.setProtected(entry.packageName, !protectedNow);
                entry.protectedApp = !protectedNow;
                if (entry.protectedApp) {
                    entry.autoDeadlineMs = 0L;
                }
                refreshEntryStatus(entry);
                sortEntries();
                if (adapter != null) {
                    adapter.notifyDataSetChanged();
                }
                refreshProtectedCount();
            }
        });
        content.findViewById(R.id.opt_app_info).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dialog.dismiss();
                openAppInfo(entry.packageName);
            }
        });
        content.findViewById(R.id.opt_cancel).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dialog.dismiss();
            }
        });

        dialog.show();
    }

    private Dialog currentDialog;

    private void showBackupProtectedDialog() {
        View content = LayoutInflater.from(this)
                .inflate(R.layout.dialog_backup_protected, null);
        TextView count = content.findViewById(R.id.backup_count);
        count.setText(getString(R.string.protected_count, prefs.protectedCount()));

        final Dialog dialog = new Dialog(this);
        prepareKaruiDialog(dialog, content);
        content.findViewById(R.id.btn_backup_cancel).setOnClickListener(
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        dialog.dismiss();
                    }
                });
        content.findViewById(R.id.btn_backup_save).setOnClickListener(
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        dialog.dismiss();
                        launchProtectedFilePicker(true);
                    }
                });
        content.findViewById(R.id.btn_backup_restore).setOnClickListener(
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        dialog.dismiss();
                        launchProtectedFilePicker(false);
                    }
                });
        dialog.show();
    }

    private void launchProtectedFilePicker(boolean backup) {
        Intent intent = new Intent(backup
                ? Intent.ACTION_CREATE_DOCUMENT
                : Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("text/plain");
        if (backup) {
            intent.putExtra(Intent.EXTRA_TITLE, "mystify-protected-apps.txt");
        }
        try {
            startActivityForResult(intent, backup
                    ? REQUEST_BACKUP_PROTECTED
                    : REQUEST_RESTORE_PROTECTED);
        } catch (Throwable t) {
            toast(getString(backup
                    ? R.string.backup_failed
                    : R.string.restore_failed));
        }
    }

    private void prepareKaruiDialog(Dialog dialog, View content) {
        currentDialog = dialog;
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(content);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            WindowManager.LayoutParams params = window.getAttributes();
            params.width = (int) (getResources().getDisplayMetrics().widthPixels * 0.9);
            params.gravity = Gravity.CENTER;
            params.windowAnimations = R.style.KaruiWindowAnim;
            window.setAttributes(params);
        }
    }

    private void showAutoDialog(final AppListAdapter.Entry entry) {
        View content = LayoutInflater.from(this).inflate(R.layout.dialog_auto, null);
        TextView title = content.findViewById(R.id.auto_title);
        TextView subtitle = content.findViewById(R.id.auto_subtitle);
        TextView current = content.findViewById(R.id.auto_current);
        final EditText input = content.findViewById(R.id.auto_seconds_input);
        final EditText minutesInput = content.findViewById(R.id.auto_minutes_input);
        final View clearButton = content.findViewById(R.id.btn_auto_clear);
        title.setText(entry.label);
        subtitle.setText(entry.packageName);

        final int currentSeconds = prefs.getAutoSeconds(entry.packageName);
        if (currentSeconds > 0) {
            current.setText(getString(R.string.auto_current_set, currentSeconds));
            minutesInput.setText(String.valueOf(currentSeconds / 60));
            input.setText(String.valueOf(currentSeconds % 60));
            clearButton.setVisibility(View.VISIBLE);
        } else {
            current.setText(getString(R.string.auto_current_none));
        }

        final Dialog dialog = new Dialog(this);
        prepareKaruiDialog(dialog, content);

        clearButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dialog.dismiss();
                prefs.setAutoSeconds(entry.packageName, 0);
                entry.autoSeconds = 0;
                entry.autoDeadlineMs = 0L;
                refreshEntryStatus(entry);
                if (adapter != null) {
                    adapter.notifyDataSetChanged();
                }
                toast(getString(R.string.auto_cleared_toast, entry.label));
            }
        });
        content.findViewById(R.id.btn_auto_cancel).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dialog.dismiss();
            }
        });
        content.findViewById(R.id.btn_auto_set).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (prefs.isProtected(entry.packageName)) {
                    dialog.dismiss();
                    toast(getString(R.string.protected_block, entry.label));
                    return;
                }
                long total;
                try {
                    long mins = parseOptional(minutesInput.getText().toString());
                    long secs = parseOptional(input.getText().toString());
                    total = mins * 60L + secs;
                } catch (NumberFormatException bad) {
                    total = -1L;
                }
                if (total < 5L || total > 86400L) {
                    toast(getString(R.string.auto_invalid));
                    return;
                }
                int seconds = (int) total;
                dialog.dismiss();
                prefs.setAutoSeconds(entry.packageName, seconds);
                entry.autoSeconds = seconds;
                entry.autoDeadlineMs = 0L;
                if (entry.running) {
                    entry.autoDeadlineMs =
                            System.currentTimeMillis() + seconds * 1000L;
                    entry.autoRemainingSec = seconds;
                    startAutoTicker();
                }
                refreshEntryStatus(entry);
                if (adapter != null) {
                    adapter.notifyDataSetChanged();
                }
                toast(getString(R.string.auto_set_toast, entry.label, seconds));
            }
        });

        dialog.show();
    }

    private static long parseOptional(String text) {
        String trimmed = text.trim();
        return trimmed.isEmpty() ? 0L : Long.parseLong(trimmed);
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
        killExecutor.execute(new Runnable() {
            @Override
            public void run() {
                Log.d(TAG, "kill start " + entry.packageName
                        + " shizukuAlive=" + Privilege.shizukuAlive()
                        + " shizukuGranted=" + Privilege.shizukuGranted());
                final boolean stopped = Privilege.forceStop(MainActivity.this, entry.packageName);
                Log.d(TAG, "kill result " + entry.packageName + " stopped=" + stopped);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (stopped) {
                            entry.slept = true;
                            entry.sleptAtMs = System.currentTimeMillis();
                            entry.running = false;
                            entry.ramPssKb = 0L;
                            entry.autoDeadlineMs = 0L;
                            refreshEntryStatus(entry);
                            sortEntries();
                            if (adapter != null) {
                                adapter.notifyDataSetChanged();
                            }
                            updateCounts();
                            toast(getString(R.string.stopped, entry.label));
                        } else if (!Privilege.shizukuGranted() && Privilege.shizukuAlive()
                                && !Privilege.isAccessibilityEnabled(MainActivity.this)) {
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
