package com.mystify.core;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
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

    private static String pendingPackage;
    private static CountDownLatch pendingLatch;
    private static int clickCount;

    /** Last foreground-sighting time per package (no-privilege recency). */
    private static final Map<String, Long> LAST_SEEN = new HashMap<>();

    /** Copy of last foreground-sighting timestamps per package. */
    public static Map<String, Long> recentSnapshot() {
        synchronized (LAST_SEEN) {
            return new HashMap<>(LAST_SEEN);
        }
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable finishRunnable = new Runnable() {
        @Override
        public void run() {
            synchronized (LOCK) {
                pendingPackage = null;
                clickCount = 0;
                if (pendingLatch != null) {
                    pendingLatch.countDown();
                    pendingLatch = null;
                }
            }
            returnToMystify();
        }
    };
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
            clickCount = 0;
            pendingLatch = new CountDownLatch(1);
            return pendingLatch;
        }
    }

    public static void cancel() {
        synchronized (LOCK) {
            pendingPackage = null;
            clickCount = 0;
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
            int stage;
            synchronized (LOCK) {
                stage = clickCount;
            }
            if (clickForceStop(root)) {
                synchronized (LOCK) {
                    clickCount++;
                    stage = clickCount;
                }
                Log.d(TAG, "tapped force stop, stage=" + stage);
                // First click may open a confirmation dialog: give it up to
                // 4 s to appear and be confirmed. A second Force stop tap
                // (dialog positive button on some OEMs) finishes quickly.
                scheduleFinish(stage >= 2 ? 800L : 4000L);
            } else if (stage >= 1 && clickOkButton(root)) {
                // Confirmation dialog with OK positive button (AOSP/Graphene).
                synchronized (LOCK) {
                    clickCount++;
                }
                Log.d(TAG, "tapped OK confirmation");
                scheduleFinish(800L);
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

    private void scheduleFinish(long delayMs) {
        handler.removeCallbacks(finishRunnable);
        handler.postDelayed(finishRunnable, delayMs);
    }

    /** Brings Mystify back to the foreground after the system App Info
     *  page (and any confirmation dialog) was used to force-stop. */
    private void returnToMystify() {
        try {
            Intent intent = new Intent(this, MainActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(intent);
        } catch (Throwable t) {
            Log.w(TAG, "could not return to Mystify", t);
            performGlobalAction(GLOBAL_ACTION_BACK);
        }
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
            if (target != null && target.isEnabled()
                    && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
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

    private static boolean clickOkButton(AccessibilityNodeInfo node) {
        if (node == null) {
            return false;
        }
        if (isOkLabel(node.getText()) || isOkLabel(node.getContentDescription())) {
            AccessibilityNodeInfo target = node;
            while (target != null && !target.isClickable()) {
                target = target.getParent();
            }
            if (target != null && target.isEnabled()
                    && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return true;
            }
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null && clickOkButton(child)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isOkLabel(CharSequence text) {
        return text != null && "ok".equals(text.toString().trim().toLowerCase());
    }

    private static boolean isForceStopLabel(CharSequence text) {
        if (text == null) {
            return false;
        }
        String value = text.toString().trim().toLowerCase();
        // Exclude the confirmation dialog title ("Force stop?") so we click
        // real buttons, not its heading.
        return value.equals("force stop")
                || (value.contains("force stop") && !value.endsWith("?"));
    }
}
