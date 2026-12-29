package com.mystify.core;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.AppOpsManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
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
                long millis = DumpParser.parseDumpTime(line, timeIdx + 6);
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
     * @param pidMap package -> pids from a ps snapshot (process-name mapping)
     */
    public static Map<String, Long> ramForPackages(List<String> packages,
            Map<String, List<Integer>> pidMap, RamListener listener) {
        Map<Integer, String> pidPackages = new HashMap<>();
        if (pidMap != null) {
            for (Map.Entry<String, List<Integer>> entry : pidMap.entrySet()) {
                for (Integer pid : entry.getValue()) {
                    pidPackages.put(pid, entry.getKey());
                }
            }
        }
        return ramForPackages(packages, null, pidPackages, listener);
    }

    /**
     * One {@code dumpsys meminfo} (no args) for both root and Shizuku, parsing
     * only the {@code Total PSS by process:} section. PIDs are mapped to
     * packages with UID-aware ps output; shared UIDs match by process name.
     * Falls back to per-PID dumpsys when the aggregate yields nothing.
     */
    public static Map<String, Long> ramForPackages(List<String> packages, PackageManager pm,
            Map<Integer, String> pidPackages, RamListener listener) {
        if (packages == null || packages.isEmpty()) {
            return null;
        }
        boolean root = rootState() == 1;
        if (!root && !shizukuGranted()) {
            return null;
        }
        if (pidPackages == null && pm != null) {
            pidPackages = runningPidPackageMap(pm);
        }
        if (pidPackages == null) {
            return null;
        }
        Set<Integer> pids = new HashSet<>();
        for (Map.Entry<Integer, String> entry : pidPackages.entrySet()) {
            if (packages.contains(entry.getValue())) {
                pids.add(entry.getKey());
            }
        }
        if (pids.isEmpty()) {
            return new HashMap<>();
        }
        Map<String, Long> result = new HashMap<>();
        boolean any = false;
        String dump = captureCommand("dumpsys meminfo");
        if (dump != null) {
            DumpParser.TotalPssResult parsed = DumpParser.parseTotalPssByProcess(dump);
            if (parsed != null) {
                any |= addAggregatePids(parsed.byPid, pidPackages, packages, result);
                any |= addAggregateNames(parsed.byName, pidPackages, packages, result);
            }
        }
        if (!any) {
            any = perPidFallback(pids, pidPackages, packages, result);
        }
        if (listener != null) {
            for (Map.Entry<String, Long> entry : result.entrySet()) {
                try {
                    listener.onPackageRam(entry.getKey(), entry.getValue().longValue());
                } catch (Throwable ignored) {
                }
            }
        }
        return any ? result : null;
    }

    /**
     * Per-PID RAM for only the given packages, for the fast path: runs
     * {@code dumpsys meminfo -s <pid>} and sums with the existing parser.
     * Used when a small number of running apps have no RAM value yet.
     */
    public static Map<String, Long> ramForPackagesPids(List<String> packages,
            Map<Integer, String> pidPackages, RamListener listener) {
        if (packages == null || packages.isEmpty() || pidPackages == null) {
            return null;
        }
        boolean root = rootState() == 1;
        if (!root && !shizukuGranted()) {
            return null;
        }
        Set<Integer> pids = new HashSet<>();
        for (Map.Entry<Integer, String> entry : pidPackages.entrySet()) {
            if (packages.contains(entry.getValue())) {
                pids.add(entry.getKey());
            }
        }
        if (pids.isEmpty()) {
            return new HashMap<>();
        }
        Map<String, Long> result = new HashMap<>();
        boolean any = perPidFallback(pids, pidPackages, packages, result);
        if (listener != null) {
            for (Map.Entry<String, Long> entry : result.entrySet()) {
                try {
                    listener.onPackageRam(entry.getKey(), entry.getValue().longValue());
                } catch (Throwable ignored) {
                }
            }
        }
        return any ? result : null;
    }

    private static boolean addAggregatePids(Map<Integer, Long> byPid,
            Map<Integer, String> pidPackages, List<String> packages, Map<String, Long> result) {
        boolean any = false;
        for (Map.Entry<Integer, Long> entry : byPid.entrySet()) {
            String pkg = pidPackages.get(entry.getKey());
            if (pkg == null || !packages.contains(pkg)) continue;
            Long previous = result.get(pkg);
            result.put(pkg, (previous == null ? 0L : previous) + entry.getValue());
            any = true;
        }
        return any;
    }

    private static boolean addAggregateNames(Map<String, Long> byName,
            Map<Integer, String> pidPackages, List<String> packages, Map<String, Long> result) {
        Map<String, String> nameToPackage = new HashMap<>();
        for (Map.Entry<Integer, String> entry : pidPackages.entrySet()) {
            nameToPackage.put(DumpParser.normalizeProcessName(entry.getValue()), entry.getValue());
        }
        boolean any = false;
        for (Map.Entry<String, Long> entry : byName.entrySet()) {
            String pkg = nameToPackage.get(entry.getKey());
            if (pkg == null || !packages.contains(pkg)) continue;
            Long previous = result.get(pkg);
            result.put(pkg, (previous == null ? 0L : previous) + entry.getValue());
            any = true;
        }
        return any;
    }

    private static boolean perPidFallback(Set<Integer> pids, Map<Integer, String> pidPackages,
            List<String> packages, Map<String, Long> result) {
        final List<Integer> pidArray = new ArrayList<>(pids);
        if (pidArray.isEmpty()) {
            return false;
        }
        final java.util.concurrent.ExecutorCompletionService<Object[]> completion =
                new java.util.concurrent.ExecutorCompletionService<>(RAM_POOL);
        for (final Integer pid : pidArray) {
            completion.submit(new Callable<Object[]>() {
                @Override
                public Object[] call() {
                    String dump = capturePidMeminfo(pid);
                    Long kb = dump == null ? null : DumpParser.parseTotalKb(dump);
                    return new Object[]{pid, kb};
                }
            });
        }
        boolean any = false;
        long deadline = System.currentTimeMillis() + 12000L;
        for (int i = 0; i < pidArray.size(); i++) {
            long waitMs = deadline - System.currentTimeMillis();
            if (waitMs <= 0L) {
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
                if (kb == null) {
                    continue;
                }
                String pkg = pidPackages.get(pid);
                if (pkg == null || !packages.contains(pkg)) {
                    continue;
                }
                Long previous = result.get(pkg);
                result.put(pkg, (previous == null ? 0L : previous) + kb);
                any = true;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (ExecutionException | RuntimeException ignored) {
                // Other pids may still report.
            }
        }
        return any;
    }

    private static String captureMeminfo() {
        return captureCommand("dumpsys meminfo");
    }

    private static String capturePidMeminfo(int pid) {
        return captureCommand("dumpsys meminfo -s " + pid);
    }

    private static String captureCommand(String command) {
        final StringBuilder output = new StringBuilder();
        LineSink sink = new LineSink() {
            @Override
            public void onLine(String line) {
                output.append(line).append('\n');
            }
        };
        boolean ok;
        if (shizukuGranted()) {
            ok = captureStreamingShizuku(command, sink);
        } else if (rootState() == 1) {
            ok = captureStreamingRoot(command, sink);
        } else {
            ok = false;
        }
        return ok ? output.toString() : null;
    }

    /** PID -> package using ps UID/PID/NAME and ApplicationInfo UIDs. */
    public static Map<Integer, String> runningPidPackageMap(PackageManager pm) {
        if (pm == null) {
            return null;
        }
        Map<Integer, List<String>> uidToPackages = new LinkedHashMap<>();
        try {
            for (ApplicationInfo info : pm.getInstalledApplications(0)) {
                if ((info.flags & ApplicationInfo.FLAG_INSTALLED) == 0) {
                    continue;
                }
                ApplicationInfo detailed = pm.getApplicationInfo(info.packageName, 0);
                if (detailed == null) {
                    continue;
                }
                List<String> packages = uidToPackages.get(detailed.uid);
                if (packages == null) {
                    packages = new ArrayList<>();
                    uidToPackages.put(detailed.uid, packages);
                }
                packages.add(info.packageName);
            }
        } catch (Throwable t) {
            return null;
        }
        String dump = captureCommand("ps -A -o UID,PID,NAME");
        if (dump == null) {
            return null;
        }
        return DumpParser.mapPidsToPackages(DumpParser.parsePsUidLines(dump), uidToPackages);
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
