package com.mystify.core;

import android.accessibilityservice.AccessibilityService;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.HashMap;
import java.util.Map;

import java.util.concurrent.CountDownLatch;

/**
 * No-Shizuku/no-root fallback: when Mystify asks to force-stop an app, this
 * service opens the system App Info page for it (started by Privilege) and
 * taps its "Force stop" button, then taps through any confirmation dialog.
 * It only ever acts while a package is pending (set from a user tap in
 * Mystify); otherwise it stays completely idle.
 */
public final class AccessibilityKillService extends AccessibilityService {

    private static final String TAG = "MystifyA11y";
    private static final Object LOCK = new Object();
    private static final long FINISH_DELAY_MS = 1500L;

    private static String pendingPackage;
    private static CountDownLatch pendingLatch;

    /** Last foreground-sighting time per package (no-privilege recency). */
    private static final Map<String, Long> LAST_SEEN = new HashMap<>();

    /** Copy of last foreground-sighting timestamps per package. */
    public static Map<String, Long> recentSnapshot() {
        synchronized (LAST_SEEN) {
            return new HashMap<>(LAST_SEEN);
        }
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean finishScheduled;
    private String lastForegroundPackage;
    private SharedPreferences seenPrefs;

    @Override
    public void onServiceConnected() {
        super.onServiceConnected();
        // Reload persisted sightings so the no-privilege fallback survives
        // process restarts (previously the in-memory map reset on reinstall
        // or process death, leaving no RUNNING marks after relaunch).
        try {
            seenPrefs = getSharedPreferences("a11y_seen", MODE_PRIVATE);
            synchronized (LAST_SEEN) {
                for (Map.Entry<String, ?> entry : seenPrefs.getAll().entrySet()) {
                    if (entry.getKey().startsWith("seen_")
                            && entry.getValue() instanceof Long) {
                        LAST_SEEN.put(entry.getKey().substring("seen_".length()),
                                (Long) entry.getValue());
                    }
                }
            }
        } catch (Throwable ignored) {
            seenPrefs = null;
        }
    }

    /** Marks a package pending and returns the latch released after tapping. */
    public static CountDownLatch begin(String packageName) {
        synchronized (LOCK) {
            pendingPackage = packageName;
            pendingLatch = new CountDownLatch(1);
            return pendingLatch;
        }
    }

    public static void cancel() {
        synchronized (LOCK) {
            pendingPackage = null;
            if (pendingLatch != null) {
                pendingLatch.countDown();
                pendingLatch = null;
            }
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event != null
                && event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && event.getPackageName() != null) {
            String pkgStr = event.getPackageName().toString();
            long now = System.currentTimeMillis();
            synchronized (LAST_SEEN) {
                LAST_SEEN.put(pkgStr, now);
            }
            if (!pkgStr.equals(lastForegroundPackage)) {
                lastForegroundPackage = pkgStr;
                if (seenPrefs != null) {
                    try {
                        seenPrefs.edit().putLong("seen_" + pkgStr, now).apply();
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
        String pending;
        synchronized (LOCK) {
            pending = pendingPackage;
        }
        if (pending == null || event == null) {
            return;
        }
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) {
            return;
        }
        try {
            if (clickForceStop(root)) {
                scheduleFinish();
            }
        } catch (Throwable t) {
            Log.w(TAG, "accessibility tap failed", t);
        }
    }

    @Override
    public void onInterrupt() {
        // Nothing to interrupt: taps are single-shot per pending package.
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        synchronized (LOCK) {
            pendingPackage = null;
            if (pendingLatch != null) {
                pendingLatch.countDown();
                pendingLatch = null;
            }
        }
        super.onDestroy();
    }

    private void scheduleFinish() {
        if (finishScheduled) {
            return;
        }
        finishScheduled = true;
        // Delay so a confirmation dialog (Force stop -> confirm) gets its
        // own window event and can be tapped too before we report done.
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                finishScheduled = false;
                synchronized (LOCK) {
                    pendingPackage = null;
                    if (pendingLatch != null) {
                        pendingLatch.countDown();
                        pendingLatch = null;
                    }
                }
            }
        }, FINISH_DELAY_MS);
    }

    private static boolean clickForceStop(AccessibilityNodeInfo node) {
        if (node == null) {
            return false;
        }
        if (isForceStopLabel(node.getText()) || isForceStopLabel(node.getContentDescription())) {
            AccessibilityNodeInfo target = node;
            while (target != null && !target.isClickable()) {
                target = target.getParent();
            }
            if (target != null && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return true;
            }
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null && clickForceStop(child)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isForceStopLabel(CharSequence text) {
        if (text == null) {
            return false;
        }
        String value = text.toString().trim().toLowerCase();
        return value.equals("force stop") || value.contains("force stop");
    }
}
