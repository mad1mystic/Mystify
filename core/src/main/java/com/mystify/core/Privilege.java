package com.mystify.core;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.provider.Settings;
import android.util.Log;
import android.view.accessibility.AccessibilityManager;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import rikka.shizuku.Shizuku;

/**
 * Force-stop backends, in preference order:
 *
 *   1. Shizuku (shell identity; no root prompt after the first grant)
 *   2. root (`su -c ...`)
 *   3. Accessibility (opens App Info and taps Force stop; user-enabled)
 *
 * Both run `am force-stop <package>`. All calls block on the caller thread;
 * MainActivity invokes them from a single background executor.
 */
public final class Privilege {

    public static final int REQUEST_CODE = 4242;
    private static final String TAG = "MystifyPriv";
    private static final long TIMEOUT_SECONDS = 15L;

    private static Boolean rootAvailable;

    private Privilege() {
    }

    public static boolean shizukuAlive() {
        try {
            return Shizuku.pingBinder();
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean shizukuGranted() {
        try {
            return shizukuAlive()
                    && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    public static void requestShizuku() {
        try {
            if (shizukuAlive() && !shizukuGranted()) {
                Shizuku.requestPermission(REQUEST_CODE);
            }
        } catch (Throwable ignored) {
            // No Shizuku manager / binder vanished; nothing to request.
        }
    }

    /** Cached root probe result without probing: -1 unknown, 0 no, 1 yes. */
    public static int rootState() {
        Boolean root = rootAvailable;
        if (root == null) {
            return -1;
        }
        return root ? 1 : 0;
    }

    /** Probes `su` once and caches the result. May show the root prompt. */
    public static synchronized boolean isRootAvailable() {
        if (rootAvailable != null) {
            return rootAvailable;
        }
        Process process = null;
        try {
            process = new ProcessBuilder("su", "-c", "id")
                    .redirectErrorStream(true)
                    .start();
            final StringBuilder output = new StringBuilder();
            final Process proc = process;
            Thread drain = new Thread(new Runnable() {
                @Override
                public void run() {
                    try (BufferedReader reader = new BufferedReader(
                            new InputStreamReader(proc.getInputStream()))) {
                        String line;
                        while ((line = reader.readLine()) != null) {
                            synchronized (output) {
                                output.append(line).append('\n');
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                }
            });
            drain.setDaemon(true);
            drain.start();

            boolean exited = waitForExit(process);
            if (!exited) {
                process.destroy();
                rootAvailable = Boolean.FALSE;
                return false;
            }
            drain.join(1000);
            boolean ok;
            synchronized (output) {
                ok = process.exitValue() == 0 && output.toString().contains("uid=0");
            }
            rootAvailable = ok;
            return ok;
        } catch (Throwable t) {
            rootAvailable = Boolean.FALSE;
            return false;
        } finally {
            if (process != null) {
                process.destroy();
            }
        }
    }

    /**
     * True when our AccessibilityKillService is enabled by the user. This is
     * the no-Shizuku/no-root fallback path (see AccessibilityKillService).
     */
    public static boolean isAccessibilityEnabled(Context context) {
        try {
            AccessibilityManager am = (AccessibilityManager) context
                    .getSystemService(Context.ACCESSIBILITY_SERVICE);
            if (am == null) {
                return false;
            }
            for (AccessibilityServiceInfo info : am.getEnabledAccessibilityServiceList(
                    AccessibilityServiceInfo.FEEDBACK_ALL_MASK)) {
                if (info.getResolveInfo() != null
                        && info.getResolveInfo().serviceInfo != null
                        && AccessibilityKillService.class.getName()
                                .equals(info.getResolveInfo().serviceInfo.name)) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
            // No accessibility framework; treat as unavailable.
        }
        return false;
    }

    /** Returns true only when the force-stop ran/clicked successfully. */
    public static boolean forceStop(Context context, String packageName) {
        String command = "am force-stop " + packageName;
        if (shizukuGranted()) {
            return runShizuku(command);
        }
        if (isRootAvailable()) {
            return runRoot(command);
        }
        if (context != null && isAccessibilityEnabled(context)) {
            return forceStopViaAccessibility(context, packageName);
        }
        return false;
    }

    private static boolean forceStopViaAccessibility(Context context, String packageName) {
        CountDownLatch latch = AccessibilityKillService.begin(packageName);
        Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + packageName));
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            context.startActivity(intent);
        } catch (Throwable t) {
            Log.w(TAG, "could not open App Info for accessibility force-stop", t);
            AccessibilityKillService.cancel();
            return false;
        }
        try {
            // The service opens App Info itself via the intent above and taps
            // Force stop (plus any confirmation); wait for its latch.
            return latch.await(12L, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            AccessibilityKillService.cancel();
            return false;
        }
    }

    /**
     * Packages with a live process right now, parsed from `ps -A`.
     *
     * Uses Shizuku only when already granted, or root only when a probe
     * already succeeded (rootState), so opening the app never triggers a
     * permission request or a su prompt on its own. Returns null when no
     * backend produced output (callers keep the previous state); an empty
     * set means the snapshot succeeded and nothing was running.
     */
    public static Set<String> runningPackages() {
        final Set<String> packages = new HashSet<>();
        LineSink sink = new LineSink() {
            @Override
            public void onLine(String line) {
                parsePsLine(line, packages);
            }
        };
        boolean ok;
        if (shizukuGranted()) {
            ok = captureStreamingShizuku("ps -A", sink);
        } else if (rootState() == 1) {
            ok = captureStreamingRoot("ps -A", sink);
        } else {
            return null;
        }
        return ok ? packages : null;
    }

    private static void parsePsLine(String line, Set<String> packages) {
        String trimmed = line.trim();
        if (trimmed.isEmpty()) {
            return;
        }
        int start = trimmed.length();
        while (start > 0 && !Character.isWhitespace(trimmed.charAt(start - 1))) {
            start--;
        }
        String name = trimmed.substring(start);
        if (name.startsWith("[") && name.endsWith("]")) {
            return;
        }
        int colon = name.indexOf(':');
        if (colon >= 0) {
            name = name.substring(0, colon);
        }
        if (name.contains(".") && name.matches("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")) {
            packages.add(name);
        }
    }

    /**
     * Most recent ACTIVITY_RESUMED time per package, from
     * `dumpsys usagestats` (readable with Shizuku/root, no Usage Access
     * grant needed). Lines look like:
     *   time="2026-12-13 08:42:30" type=ACTIVITY_RESUMED package=com.x ...
     * Parsed line-by-line as the stream arrives (no whole-dump buffering).
     * Returns null when no backend produced output.
     */
    public static Map<String, Long> lastOpenedPackages() {
        String command = "dumpsys usagestats | grep -E "
                + "'type=(ACTIVITY_RESUMED|MOVE_TO_FOREGROUND)'";
        final Map<String, Long> latest = new HashMap<>();
        final SimpleDateFormat format =
                new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);
        format.setLenient(false);
        LineSink sink = new LineSink() {
            @Override
            public void onLine(String line) {
                int timeIdx = line.indexOf("time=\"");
                int pkgIdx = line.indexOf("package=");
                if (timeIdx < 0 || pkgIdx < 0) {
                    return;
                }
                int timeEnd = line.indexOf('"', timeIdx + 6);
                int pkgEnd = line.indexOf(' ', pkgIdx + 8);
                if (timeEnd < 0) {
                    return;
                }
                if (pkgEnd < 0) {
                    pkgEnd = line.length();
                }
                String pkg = line.substring(pkgIdx + 8, pkgEnd);
                try {
                    Date date = format.parse(line.substring(timeIdx + 6, timeEnd));
                    if (date == null) {
                        return;
                    }
                    long millis = date.getTime();
                    Long prev = latest.get(pkg);
                    if (prev == null || millis > prev) {
                        latest.put(pkg, millis);
                    }
                } catch (ParseException ignored) {
                    // Skip malformed lines; ordering falls back for them.
                }
            }
        };
        boolean ok;
        if (shizukuGranted()) {
            ok = captureStreamingShizuku(command, sink);
        } else if (rootState() == 1) {
            ok = captureStreamingRoot(command, sink);
        } else {
            return null;
        }
        return ok ? latest : null;
    }

    private interface LineSink {
        void onLine(String line);
    }

    private static boolean captureStreamingShizuku(String command, LineSink sink) {
        Process process = null;
        try {
            Method newProcess = Shizuku.class.getDeclaredMethod(
                    "newProcess", String[].class, String[].class, String.class);
            newProcess.setAccessible(true);
            process = (Process) newProcess.invoke(null,
                    new String[]{"sh", "-c", command}, null, null);
            if (process == null) {
                return false;
            }
            return captureStreaming(process, sink);
        } catch (Throwable t) {
            Log.w(TAG, "Shizuku capture failed", t);
            return false;
        } finally {
            if (process != null) {
                process.destroy();
            }
        }
    }

    private static boolean captureStreamingRoot(String command, LineSink sink) {
        Process process = null;
        try {
            process = new ProcessBuilder("su", "-c", command)
                    .redirectErrorStream(true)
                    .start();
            return captureStreaming(process, sink);
        } catch (Throwable t) {
            Log.w(TAG, "root capture failed", t);
            return false;
        } finally {
            if (process != null) {
                process.destroy();
            }
        }
    }

    /**
     * Streams stdout line-by-line into the sink, so multi-hundred-KB dumps
     * never sit in a StringBuilder/roster of split lines. Waits for exit
     * before finishing (dumpsys writes newest events last, so returning
     * early would lose exactly those). Sink is only called from the reader
     * thread; the join below makes its writes visible to the caller.
     */
    private static boolean captureStreaming(final Process process, final LineSink sink) {
        Thread reader = new Thread(new Runnable() {
            @Override
            public void run() {
                try (BufferedReader in = new BufferedReader(
                        new InputStreamReader(process.getInputStream()))) {
                    String line;
                    while ((line = in.readLine()) != null) {
                        sink.onLine(line);
                    }
                } catch (Throwable ignored) {
                }
            }
        });
        reader.setDaemon(true);
        reader.start();
        readAsync(process.getErrorStream());
        boolean exited = waitForExit(process);
        try {
            reader.join(2000L);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        return exited;
    }

    private static boolean runShizuku(String command) {
        Process process = null;
        try {
            // Shizuku 13 keeps newProcess private; reflection is the only way
            // to spawn a shell without shipping a UserService + AIDL.
            Method newProcess = Shizuku.class.getDeclaredMethod(
                    "newProcess", String[].class, String[].class, String.class);
            newProcess.setAccessible(true);
            process = (Process) newProcess.invoke(null,
                    new String[]{"sh", "-c", command}, null, null);
            if (process == null) {
                return false;
            }
            drain(process);
            boolean exited = waitForExit(process);
            if (!exited) {
                process.destroy();
                return false;
            }
            return process.exitValue() == 0;
        } catch (Throwable t) {
            Log.w(TAG, "Shizuku force-stop failed", t);
            return false;
        } finally {
            if (process != null) {
                process.destroy();
            }
        }
    }

    private static boolean runRoot(String command) {
        Process process = null;
        try {
            process = new ProcessBuilder("su", "-c", command)
                    .redirectErrorStream(true)
                    .start();
            drain(process);
            boolean exited = waitForExit(process);
            if (!exited) {
                process.destroy();
                return false;
            }
            return process.exitValue() == 0;
        } catch (Throwable t) {
            Log.w(TAG, "root force-stop failed", t);
            return false;
        } finally {
            if (process != null) {
                process.destroy();
            }
        }
    }

    /**
     * ShizukuRemoteProcess.exitValue() throws IllegalArgumentException while
     * the remote process is still alive, and Process.waitFor(timeout) only
     * handles IllegalThreadStateException, so poll the exit code ourselves.
     */
    private static boolean waitForExit(Process process) {
        long deadline = System.currentTimeMillis() + TIMEOUT_SECONDS * 1000L;
        while (System.currentTimeMillis() < deadline) {
            try {
                process.exitValue();
                return true;
            } catch (IllegalArgumentException stillRunning) {
                try {
                    Thread.sleep(50L);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
        }
        return false;
    }

    private static void drain(final Process process) {
        readAsync(process.getInputStream());
        readAsync(process.getErrorStream());
    }

    private static void readAsync(final InputStream stream) {
        Thread thread = new Thread(new Runnable() {
            @Override
            public void run() {
                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(stream))) {
                    while (reader.readLine() != null) {
                        // Drain so am / su cannot block on a full pipe.
                    }
                } catch (Throwable ignored) {
                }
            }
        });
        thread.setDaemon(true);
        thread.start();
    }
}
