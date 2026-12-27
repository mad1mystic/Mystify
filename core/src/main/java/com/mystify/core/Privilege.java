package com.mystify.core;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.AppOpsManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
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

    /** Parallel per-pid dumpsys workers (RAM polling only, foreground).
     *  Each `dumpsys meminfo` costs ~1 s of device work, so a 2-thread pool
     *  made a 16-process snapshot take ~10 s; 8 threads plus streaming
     *  results fills rows in ~1-3 s instead. */
    private static final ExecutorService RAM_POOL = Executors.newFixedThreadPool(
            8, new java.util.concurrent.ThreadFactory() {
                @Override
                public Thread newThread(Runnable runnable) {
                    Thread thread = new Thread(runnable, "mystify-ram");
                    thread.setDaemon(true);
                    return thread;
                }
            });

    /** Daemon pool for time-boxed Shizuku calls. After long backgrounding the
     *  Shizuku manager process can be frozen by the system, and a binder call
     *  into it blocks until it thaws (observed ~15 s stalls on first kill
     *  after returning). Time-boxing lets force-stop fall through to
     *  root/accessibility instead of hanging on "Preparing...". */
    private static final ExecutorService SHIZUKU_POOL = Executors.newCachedThreadPool(
            new java.util.concurrent.ThreadFactory() {
                @Override
                public Thread newThread(Runnable runnable) {
                    Thread thread = new Thread(runnable, "mystify-shizuku");
                    thread.setDaemon(true);
                    return thread;
                }
            });

    private static Boolean callShizukuWithTimeout(final String command, long seconds) {
        try {
            return SHIZUKU_POOL.submit(new Callable<Boolean>() {
                @Override
                public Boolean call() {
                    // Grant check + command on the same worker: if the binder
                    // is frozen this blocks here and the caller times out.
                    if (!shizukuGranted()) {
                        return null;
                    }
                    return runShizuku(command);
                }
            }).get(seconds, TimeUnit.SECONDS);
        } catch (Exception ignored) {
            return null;
        }
    }
    private static final String TAG = "MystifyPriv";
    private static final long TIMEOUT_SECONDS = 15L;

    private static volatile Boolean rootAvailable;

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

            // Short probe timeout: an unanswered su prompt must not stall
            // the first force-stop for the full 15 s command timeout.
            boolean exited = waitForExit(process, 4L);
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
        Boolean viaShizuku = callShizukuWithTimeout(command, 6L);
        if (viaShizuku != null) {
            return viaShizuku;
        }
        boolean accessibilityEnabled = context != null && isAccessibilityEnabled(context);
        // If the user opted into Accessibility and root has not already been
        // granted in this process, go straight to Accessibility instead of
        // surprising them with a `su` authorisation prompt on first kill.
        if (accessibilityEnabled && rootState() != 1) {
            return forceStopViaAccessibility(context, packageName);
        }
        if (isRootAvailable()) {
            return runRoot(command);
        }
        if (accessibilityEnabled) {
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
    /** True when the user granted Usage Access to Mystify. */
    public static boolean hasUsageAccess(Context context) {
        try {
            AppOpsManager ops = (AppOpsManager) context.getSystemService(Context.APP_OPS_SERVICE);
            return ops != null && ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                    android.os.Process.myUid(), context.getPackageName()) == AppOpsManager.MODE_ALLOWED;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Last foreground time per package from UsageStats events (last 6 h).
     * No-privilege fallback for recency/running marks when ps is
     * unavailable (no Shizuku/root): packages foregrounded recently are
     * treated as running for display/sorting purposes. Null when Usage
     * Access is not granted.
     */
    public static Map<String, Long> usageRecency(Context context) {
        if (!hasUsageAccess(context)) {
            return null;
        }
        try {
            UsageStatsManager usm = (UsageStatsManager) context
                    .getSystemService(Context.USAGE_STATS_SERVICE);
            if (usm == null) {
                return null;
            }
            long end = System.currentTimeMillis();
            long begin = end - 6L * 3600L * 1000L;
            Map<String, Long> latest = new HashMap<>();
            UsageEvents events = usm.queryEvents(begin, end);
            if (events == null) {
                return latest;
            }
            UsageEvents.Event event = new UsageEvents.Event();
            while (events.hasNextEvent()) {
                events.getNextEvent(event);
                if (event.getEventType() == UsageEvents.Event.MOVE_TO_FOREGROUND
                        && event.getPackageName() != null) {
                    String pkg = event.getPackageName();
                    Long ts = event.getTimeStamp();
                    Long prev = latest.get(pkg);
                    if (prev == null || ts > prev) {
                        latest.put(pkg, ts);
                    }
                }
            }
            return latest;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** One `ps -A` snapshot: live package names plus their pids. */
    public static final class RunningSnapshot {
        public final Set<String> packages;
        public final Map<String, List<Integer>> pids;

        RunningSnapshot(Set<String> packages, Map<String, List<Integer>> pids) {
            this.packages = packages;
            this.pids = pids;
        }
    }

    /**
     * Single `ps -A` stream parsed once into both the running-package set
     * and the pid map (the RAM poller reuses it instead of spawning a
     * second ps). Null when no backend produced output.
     */
    public static RunningSnapshot runningSnapshot() {
        final Set<String> packages = new HashSet<>();
        final Map<String, List<Integer>> pids = new LinkedHashMap<>();
        LineSink sink = new LineSink() {
            @Override
            public void onLine(String line) {
                parsePsSnapshotLine(line, packages, pids);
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
        return ok ? new RunningSnapshot(packages, pids) : null;
    }

    public static Set<String> runningPackages() {
        RunningSnapshot snapshot = runningSnapshot();
        return snapshot == null ? null : snapshot.packages;
    }

    private static void parsePsSnapshotLine(String line, Set<String> packages,
            Map<String, List<Integer>> pids) {
        String trimmed = line.trim();
        if (trimmed.isEmpty()) {
            return;
        }
        String[] parts = trimmed.split("\\s+");
        if (parts.length < 2) {
            return;
        }
        String name = parts[parts.length - 1];
        if (name.startsWith("[") && name.endsWith("]")) {
            return;
        }
        int colon = name.indexOf(':');
        if (colon >= 0) {
            name = name.substring(0, colon);
        }
        if (!isPackageName(name)) {
            return;
        }
        packages.add(name);
        try {
            int pid = Integer.parseInt(parts[1]);
            List<Integer> list = pids.get(name);
            if (list == null) {
                list = new ArrayList<>();
                pids.put(name, list);
            }
            list.add(pid);
        } catch (NumberFormatException ignored) {
            // Package name still recorded; pid just unavailable.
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
        LineSink sink = new LineSink() {
            @Override
            public void onLine(String line) {
                int timeIdx = line.indexOf("time=\"");
                int pkgIdx = line.indexOf("package=");
                if (timeIdx < 0 || pkgIdx < 0) {
                    return;
                }
                long millis = parseDumpTime(line, timeIdx + 6);
                if (millis < 0L) {
                    return;
                }
                int pkgEnd = line.indexOf(' ', pkgIdx + 8);
                if (pkgEnd < 0) {
                    pkgEnd = line.length();
                }
                String pkg = line.substring(pkgIdx + 8, pkgEnd);
                Long prev = latest.get(pkg);
                if (prev == null || millis > prev) {
                    latest.put(pkg, millis);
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

    private static boolean isPackageName(String name) {
        if (name.indexOf('.') < 0) {
            return false;
        }
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '_' || c == '.';
            if (!ok) {
                return false;
            }
        }
        return true;
    }

    /**
     * Parses a fixed-format dumpsys timestamp ("yyyy-MM-dd HH:mm:ss" at the
     * given offset) into epoch milliseconds without date-object allocation.
     * Ordering-only: a constant timezone shift cancels out when comparing
     * two events. Returns -1 on malformed input.
     */
    private static long parseDumpTime(String line, int off) {
        if (off + 19 > line.length()
                || line.charAt(off + 4) != '-' || line.charAt(off + 7) != '-'
                || line.charAt(off + 10) != ' '
                || line.charAt(off + 13) != ':' || line.charAt(off + 16) != ':') {
            return -1L;
        }
        int year = digits(line, off, 4);
        int month = digits(line, off + 5, 2);
        int day = digits(line, off + 8, 2);
        int hour = digits(line, off + 11, 2);
        int minute = digits(line, off + 14, 2);
        int second = digits(line, off + 17, 2);
        if (year < 0 || month < 1 || month > 12 || day < 1 || day > 31
                || hour < 0 || minute < 0 || second < 0) {
            return -1L;
        }
        int y = month <= 2 ? year - 1 : year;
        int era = Math.floorDiv(y, 400);
        int yoe = y - era * 400;
        int mp = (month + 9) % 12;
        int doy = (153 * mp + 2) / 5 + day - 1;
        int doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
        long days = era * 146097L + doe - 719468L;
        return (((days * 24L + hour) * 60L + minute) * 60L + second) * 1000L;
    }

    private static int digits(String line, int off, int count) {
        int value = 0;
        for (int i = 0; i < count; i++) {
            char c = line.charAt(off + i);
            if (c < '0' || c > '9') {
                return -1;
            }
            value = value * 10 + (c - '0');
        }
        return value;
    }

    /**
     * Accurate per-package PSS in KB for the given packages (main + child
     * processes summed). Preferred sources, in order:
     *   root:    /proc/<pid>/smaps_rollup Pss lines (instant, exact PSS)
     *   Shizuku: `dumpsys meminfo <pkg>` loop (exact PSS, ~0.8 s/package)
     * Returns null when no backend is available; polling is the caller's
     * job and must only happen while Mystify is in the foreground.
     */
    /** Receives each package's RAM as soon as all its processes reported,
     *  from the polling thread (callers must hop to the UI thread). */
    public interface RamListener {
        void onPackageRam(String packageName, long kb);
    }

    public static Map<String, Long> ramForPackages(List<String> packages) {
        return ramForPackages(packages, null, null);
    }

    /**
     * @param pidMap snapshot from runningSnapshot(), or null to fetch a
     *               fresh one. Reusing the refresh snapshot saves a `ps`.
     */
    public static Map<String, Long> ramForPackages(List<String> packages,
            Map<String, List<Integer>> pidMap) {
        return ramForPackages(packages, pidMap, null);
    }

    public static Map<String, Long> ramForPackages(List<String> packages,
            Map<String, List<Integer>> pidMap, final RamListener listener) {
        if (packages == null || packages.isEmpty()) {
            return null;
        }
        boolean root = rootState() == 1;
        if (!root && !shizukuGranted()) {
            return null;
        }
        if (pidMap == null) {
            pidMap = runningPidMap();
        }
        if (pidMap == null) {
            return null;
        }
        final Map<Integer, String> pidToPackage = new HashMap<>();
        StringBuilder pidList = new StringBuilder();
        for (String pkg : packages) {
            List<Integer> list = pidMap.get(pkg);
            if (list == null) {
                continue;
            }
            for (Integer pid : list) {
                pidToPackage.put(pid, pkg);
                pidList.append(pid).append(' ');
            }
        }
        final Map<String, Long> result = new HashMap<>();
        if (pidToPackage.isEmpty()) {
            return result;
        }
        String pidArg = pidList.toString().trim();
        if (root) {
            final String[] current = new String[1];
            String command = "for p in " + pidArg
                    + "; do echo PID $p; grep '^Pss:' /proc/$p/smaps_rollup 2>/dev/null; done";
            boolean ok = captureStreamingRoot(command, new LineSink() {
                @Override
                public void onLine(String line) {
                    String trimmed = line.trim();
                    if (trimmed.startsWith("PID ")) {
                        try {
                            current[0] = pidToPackage.get(
                                    Integer.parseInt(trimmed.substring(4).trim()));
                        } catch (NumberFormatException ignored) {
                            current[0] = null;
                        }
                    } else if (trimmed.startsWith("Pss:") && current[0] != null) {
                        Long kb = firstNumberKb(trimmed.substring(4));
                        if (kb != null) {
                            Long prev = result.get(current[0]);
                            result.put(current[0], (prev == null ? 0L : prev) + kb);
                        }
                    }
                }
            });
            return ok ? result : null;
        }
        // Shizuku: one `dumpsys meminfo -s <pid>` per process, 8 in parallel,
        // delivered in completion order so fast rows appear immediately
        // instead of waiting for the slowest pid in the batch.
        final List<Integer> pidArray = new ArrayList<>(pidToPackage.keySet());
        final Map<String, Integer> pending = new HashMap<>();
        for (Integer pid : pidArray) {
            String pkg = pidToPackage.get(pid);
            Integer count = pending.get(pkg);
            pending.put(pkg, count == null ? 1 : count + 1);
        }
        java.util.concurrent.ExecutorCompletionService<Object[]> completion =
                new java.util.concurrent.ExecutorCompletionService<>(RAM_POOL);
        for (final Integer pid : pidArray) {
            completion.submit(new Callable<Object[]>() {
                @Override
                public Object[] call() {
                    final long[] value = {-1L};
                    boolean ok = captureStreamingShizuku("dumpsys meminfo -s " + pid,
                            new LineSink() {
                                @Override
                                public void onLine(String line) {
                                    String trimmed = line.trim();
                                    if (value[0] < 0L && trimmed.startsWith("TOTAL PSS:")) {
                                        Long kb = firstNumberKb(
                                                trimmed.substring("TOTAL PSS:".length()));
                                        if (kb != null) {
                                            value[0] = kb;
                                        }
                                    }
                                }
                            });
                    return ok && value[0] >= 0L
                            ? new Object[]{pid, Long.valueOf(value[0])}
                            : new Object[]{pid, null};
                }
            });
        }
        boolean anyOk = false;
        long deadline = System.currentTimeMillis() + 12000L;
        for (int i = 0; i < pidArray.size(); i++) {
            long waitMs = deadline - System.currentTimeMillis();
            if (waitMs <= 0L) {
                Log.w(TAG, "meminfo batch timed out with "
                        + (pidArray.size() - i) + " pending");
                break;
            }
            try {
                Future<Object[]> done = completion.poll(waitMs, TimeUnit.MILLISECONDS);
                if (done == null) {
                    break;
                }
                Object[] item = done.get();
                if (item == null) {
                    continue;
                }
                int pid = (Integer) item[0];
                Long kb = (Long) item[1];
                String pkg = pidToPackage.get(pid);
                Integer left = pending.get(pkg);
                left = left == null ? 0 : left - 1;
                pending.put(pkg, left);
                if (kb == null) {
                    // A failed pid must still count down, otherwise the
                    // package's streamed value would never be delivered.
                    continue;
                }
                anyOk = true;
                Long prev = result.get(pkg);
                long total = (prev == null ? 0L : prev) + kb;
                result.put(pkg, total);
                if (listener != null) {
                    try {
                        // Stream partial totals as each pid completes so RAM
                        // shows up promptly instead of waiting for every pid
                        // of the package (and the slowest dumpsys) to finish.
                        listener.onPackageRam(pkg, total);
                    } catch (Throwable ignored) {
                    }
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                break;
            } catch (ExecutionException | RuntimeException failed) {
                // Skip; others may still report.
            }
        }
        return anyOk ? result : null;
    }

    /** Package -> pids from one `ps -A` snapshot. Null when unavailable. */
    public static Map<String, List<Integer>> runningPidMap() {
        final Map<String, List<Integer>> map = new LinkedHashMap<>();
        LineSink sink = new LineSink() {
            @Override
            public void onLine(String line) {
                String trimmed = line.trim();
                if (trimmed.isEmpty()) {
                    return;
                }
                String[] parts = trimmed.split("\\s+");
                if (parts.length < 2) {
                    return;
                }
                int pid;
                try {
                    pid = Integer.parseInt(parts[1]);
                } catch (NumberFormatException ignored) {
                    return;
                }
                String name = parts[parts.length - 1];
                if (name.startsWith("[") && name.endsWith("]")) {
                    return;
                }
                int colon = name.indexOf(':');
                if (colon >= 0) {
                    name = name.substring(0, colon);
                }
                if (!isPackageName(name)) {
                    return;
                }
                List<Integer> list = map.get(name);
                if (list == null) {
                    list = new ArrayList<>();
                    map.put(name, list);
                }
                list.add(pid);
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
        return ok ? map : null;
    }

    /** First integer (commas allowed) in a fragment, e.g. " 127,541  TOTAL". */
    private static Long firstNumberKb(String fragment) {
        long value = 0;
        boolean found = false;
        for (int i = 0; i < fragment.length(); i++) {
            char c = fragment.charAt(i);
            if (c >= '0' && c <= '9') {
                value = value * 10 + (c - '0');
                found = true;
            } else if (found) {
                return value;
            }
        }
        return found ? value : null;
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

    /**
     * Pauses/resumes an app's background activities via AppOps
     * RUN_ANY_IN_BACKGROUND (ignore = paused in background, default =
     * resumed). Notifications and FCM delivery keep working; only
     * background starts/jobs/wakelocks are held. Shizuku or root only.
     */
    public static boolean setBackgroundPaused(String packageName, boolean paused) {
        String command = "cmd appops set " + packageName
                + " RUN_ANY_IN_BACKGROUND " + (paused ? "ignore" : "default");
        if (shizukuGranted()) {
            return runShizuku(command);
        }
        if (isRootAvailable()) {
            return runRoot(command);
        }
        return false;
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
        return waitForExit(process, TIMEOUT_SECONDS);
    }

    private static boolean waitForExit(Process process, long timeoutSeconds) {
        long deadline = System.currentTimeMillis() + timeoutSeconds * 1000L;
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
