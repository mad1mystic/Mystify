package com.mystify.core;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.AppOpsManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.IBinder;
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

    private static final Object MEM_SERVICE_LOCK = new Object();
    private static volatile IMemService memService;
    private static volatile boolean memServiceBinding;
    private static volatile Shizuku.UserServiceArgs memServiceArgs;
    private static volatile CountDownLatch memServiceReady = new CountDownLatch(1);
    private static final ServiceConnection MEM_SERVICE_CONNECTION = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            memService = IMemService.Stub.asInterface(binder);
            memServiceBinding = false;
            memServiceReady.countDown();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            memService = null;
            memServiceBinding = false;
            memServiceReady = new CountDownLatch(1);
        }
    };

    /** Start binding the Shizuku memory UserService early (off main thread). */
    public static void warmMemService(final Context context) {
        if (context == null || memService != null || !shizukuGranted()) {
            return;
        }
        Thread thread = new Thread(new Runnable() {
            @Override
            public void run() {
                getMemService(context);
            }
        }, "mystify-mem-bind");
        thread.setDaemon(true);
        thread.start();
    }

    private static IMemService getMemService(Context context) {
        IMemService service = memService;
        if (service != null) {
            try {
                if (service.asBinder().pingBinder()) {
                    return service;
                }
            } catch (Throwable ignored) {
            }
            memService = null;
        }
        if (context == null || !shizukuGranted()) {
            return null;
        }
        synchronized (MEM_SERVICE_LOCK) {
            service = memService;
            if (service != null) {
                return service;
            }
            if (memServiceArgs == null) {
                Context app = context.getApplicationContext();
                if (app == null) {
                    app = context;
                }
                memServiceArgs = new Shizuku.UserServiceArgs(
                        new ComponentName(app.getPackageName(),
                                MemUserService.class.getName()))
                        .daemon(false)
                        .processNameSuffix("mem_service")
                        .debuggable(false)
                        .version(1)
                        .tag("MystifyMemService");
            }
            if (!memServiceBinding) {
                memServiceBinding = true;
                if (memServiceReady.getCount() == 0) {
                    memServiceReady = new CountDownLatch(1);
                }
                try {
                    Shizuku.bindUserService(memServiceArgs, MEM_SERVICE_CONNECTION);
                } catch (Throwable t) {
                    memServiceBinding = false;
                    memServiceReady.countDown();
                    Log.w(TAG, "Shizuku mem UserService bind failed", t);
                    return null;
                }
            }
        }
        try {
            memServiceReady.await(3L, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        return memService;
    }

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
     *   Shizuku: shell-identity UserService getProcessMemoryInfo (all pids
     *            in one call, ~40 ms), dumpsys fallback if binding fails
     * Returns null when no backend is available; polling is the caller's
     * job and must only happen while Mystify is in the foreground.
     */
    /** Receives each package's RAM as soon as all its processes reported,
     *  from the polling thread (callers must hop to the UI thread). */
    public interface RamListener {
        void onPackageRam(String packageName, long kb);
    }

    /**
     * Memory per running app, matched by process name from a ps snapshot.
     * The listener gets each app as soon as all of its processes have
     * reported, in the order the packages were given.
     */
    public static Map<String, Long> ramForPackages(Context context, List<String> packages,
            Map<String, List<Integer>> pidMap, RamListener listener) {
        boolean root = rootState() == 1;
        if (packages == null || packages.isEmpty() || (!root && !shizukuGranted())) {
            return null;
        }
        if (pidMap == null) {
            pidMap = runningPidMap();
        }
        if (pidMap == null) {
            return null;
        }
        // A freshly installed/opened app can appear in the list before the
        // cached ps snapshot knows its pid. Refresh `ps` once for any
        // requested package missing from the map so it still gets RAM in
        // this poll instead of waiting for the next running refresh.
        boolean missingPid = false;
        for (String pkg : packages) {
            if (!pidMap.containsKey(pkg)) {
                missingPid = true;
                break;
            }
        }
        if (missingPid) {
            Map<String, List<Integer>> fresh = runningPidMap();
            if (fresh == null) {
                // Cannot distinguish "no live process" from a failed ps
                // snapshot; report unavailable instead of zeroing every row.
                return null;
            }
            Map<String, List<Integer>> merged = new HashMap<>(pidMap);
            for (String pkg : packages) {
                List<Integer> list = fresh.get(pkg);
                if (list != null) {
                    merged.put(pkg, list);
                } else {
                    // The package is genuinely absent from the fresh snapshot.
                    merged.remove(pkg);
                }
            }
            pidMap = merged;
        }
        final Map<String, Long> result = new HashMap<>();
        final Map<String, Integer> pending = new HashMap<>();
        final Map<Integer, String> owner = new LinkedHashMap<>();
        for (String pkg : packages) {
            List<Integer> list = pidMap.get(pkg);
            if (list == null) {
                continue;
            }
            pending.put(pkg, list.size());
            for (Integer pid : list) {
                owner.put(pid, pkg);
            }
        }
        if (owner.isEmpty()) {
            // Privileges are available and none of the requested packages has
            // a live process; an empty map (not null) tells the caller the
            // answer is genuinely zero/no process, not "unavailable".
            return new HashMap<>();
        }
        final Set<String> notified = new HashSet<>();
        final List<Integer> unresolved = new ArrayList<>();
        // Fast path: one binder call in the shell-identity Shizuku
        // UserService returns PSS for all pids at once. Calling the same
        // ActivityManager API from the app uid returns zeroed entries.
        // A zero in the array can also mean a process in another profile
        // (work profile) or a frozen process; those pids fall through to the
        // local dumpsys path below so multi-profile RAM is not dropped.
        if (!root) {
            long started = System.currentTimeMillis();
            IMemService service = getMemService(context);
            if (service != null) {
                int[] pidArray = new int[owner.size()];
                int index = 0;
                for (Integer pid : owner.keySet()) {
                    pidArray[index++] = pid;
                }
                try {
                    long[] pss = service.getProcessMemoryInfo(pidArray);
                    if (pss != null && pss.length == pidArray.length) {
                        for (int i = 0; i < pss.length; i++) {
                            if (pss[i] <= 0L) {
                                unresolved.add(pidArray[i]);
                                continue;
                            }
                            recordPidPss(pidArray[i], pss[i], owner, result, pending,
                                    notified, listener);
                        }
                        Log.d(TAG, "meminfo " + pidArray.length + " pids "
                                + (System.currentTimeMillis() - started)
                                + "ms result=" + result.size()
                                + " unresolved=" + unresolved.size());
                    } else {
                        for (Integer pid : owner.keySet()) {
                            unresolved.add(pid);
                        }
                    }
                } catch (Throwable t) {
                    memService = null;
                    Log.w(TAG, "Shizuku meminfo failed", t);
                    for (Integer pid : owner.keySet()) {
                        unresolved.add(pid);
                    }
                }
            } else {
                for (Integer pid : owner.keySet()) {
                    unresolved.add(pid);
                }
            }
            // Fallback: one shell launches per-pid `dumpsys meminfo -s
            // --local` for every pid the fast path could not resolve.
            if (!unresolved.isEmpty()) {
                if (!collectDumpsysPss(unresolved, owner, result, pending,
                        notified, listener)) {
                    return null;
                }
            }
            notifyUnnotified(result, notified, listener);
            return result;
        }
        // Root: one command reads every process (as in 2.0.1). Anything it
        // cannot answer, e.g. on kernels without smaps_rollup, uses dumpsys.
        final Map<Integer, Long> preRead = readSmapsRollup(owner.keySet());
        final Set<Integer> rootUnresolved = new HashSet<>();
        for (Integer pid : owner.keySet()) {
            Long kb = preRead.get(pid);
            if (kb != null && kb > 0L) {
                recordPidPss(pid, kb, owner, result, pending, notified, listener);
            } else {
                rootUnresolved.add(pid);
            }
        }
        if (!rootUnresolved.isEmpty()) {
            java.util.concurrent.ExecutorCompletionService<Object[]> done =
                    new java.util.concurrent.ExecutorCompletionService<>(RAM_POOL);
            List<Future<Object[]>> futures = new ArrayList<>();
            for (final Integer pid : rootUnresolved) {
                futures.add(done.submit(new Callable<Object[]>() {
                    @Override
                    public Object[] call() {
                        String dump = capturePidMeminfo(pid);
                        if (dump == null) {
                            return new Object[]{pid, null, Boolean.FALSE};
                        }
                        return new Object[]{pid, DumpParser.parseTotalKb(dump),
                                Boolean.TRUE};
                    }
                }));
            }
            long deadline = System.currentTimeMillis() + 20000L;
            boolean complete = true;
            try {
                for (int i = 0; i < futures.size(); i++) {
                    Future<Object[]> next = done.poll(
                            Math.max(0L, deadline - System.currentTimeMillis()),
                            TimeUnit.MILLISECONDS);
                    if (next == null) {
                        complete = false;
                        break;
                    }
                    Object[] item;
                    try {
                        item = next.get();
                    } catch (ExecutionException failed) {
                        complete = false;
                        continue;
                    }
                    if (!Boolean.TRUE.equals(item[2])) {
                        complete = false;
                        continue;
                    }
                    Long kb = (Long) item[1];
                    if (kb != null && kb > 0L) {
                        recordPidPss((Integer) item[0], kb, owner, result, pending,
                                notified, listener);
                    }
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                complete = false;
            }
            for (Future<Object[]> future : futures) {
                future.cancel(false);
            }
            if (!complete) {
                return null;
            }
        }
        notifyUnnotified(result, notified, listener);
        return result;
    }

    private static void recordPidPss(int pid, long kb, Map<Integer, String> owner,
            Map<String, Long> result, Map<String, Integer> pending,
            Set<String> notified, RamListener listener) {
        String pkg = owner.get(pid);
        if (pkg == null) {
            return;
        }
        Long previous = result.get(pkg);
        result.put(pkg, (previous == null ? 0L : previous) + kb);
        Integer left = pending.get(pkg);
        if (left != null) {
            left = left - 1;
            pending.put(pkg, left);
            if (left == 0 && listener != null && notified.add(pkg)) {
                try {
                    listener.onPackageRam(pkg, result.get(pkg));
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static boolean collectDumpsysPss(List<Integer> pids,
            final Map<Integer, String> owner, final Map<String, Long> result,
            final Map<String, Integer> pending, final Set<String> notified,
            final RamListener listener) {
        if (pids.isEmpty()) {
            return true;
        }
        StringBuilder cmd = new StringBuilder("for p in ");
        for (Integer pid : pids) {
            cmd.append(pid).append(' ');
        }
        cmd.append("; do (timeout 4 dumpsys meminfo -s --local $p"
                + " | awk -v p=$p '/TOTAL PSS:/{print p, $3; exit}') & done; wait");
        return captureStreamingShizuku(cmd.toString(), new LineSink() {
            @Override
            public void onLine(String line) {
                String trimmed = line.trim();
                int space = trimmed.indexOf(' ');
                if (space <= 0) {
                    return;
                }
                Integer pid;
                try {
                    pid = Integer.valueOf(trimmed.substring(0, space).trim());
                } catch (NumberFormatException ignored) {
                    return;
                }
                if (!owner.containsKey(pid)) {
                    return;
                }
                Long kb = firstNumberKb(trimmed.substring(space + 1));
                if (kb != null && kb > 0L) {
                    recordPidPss(pid, kb, owner, result, pending, notified, listener);
                }
            }
        });
    }

    private static void notifyUnnotified(Map<String, Long> result, Set<String> notified,
            RamListener listener) {
        if (listener == null) {
            return;
        }
        for (Map.Entry<String, Long> entry : result.entrySet()) {
            if (!notified.add(entry.getKey())) {
                continue;
            }
            try {
                listener.onPackageRam(entry.getKey(), entry.getValue());
            } catch (Throwable ignored) {
            }
        }
    }

    private static Map<Integer, Long> readSmapsRollup(Set<Integer> pids) {
        final Map<Integer, Long> values = new HashMap<>();
        if (pids.isEmpty()) {
            return values;
        }
        StringBuilder list = new StringBuilder();
        for (Integer pid : pids) {
            list.append(pid).append(' ');
        }
        final Integer[] current = new Integer[1];
        captureStreamingRoot("for p in " + list.toString().trim()
                + "; do echo PID $p; grep '^Pss:' /proc/$p/smaps_rollup 2>/dev/null; done",
                new LineSink() {
                    @Override
                    public void onLine(String line) {
                        String trimmed = line.trim();
                        if (trimmed.startsWith("PID ")) {
                            try {
                                current[0] = Integer.valueOf(trimmed.substring(4).trim());
                            } catch (NumberFormatException ignored) {
                                current[0] = null;
                            }
                        } else if (trimmed.startsWith("Pss:") && current[0] != null) {
                            Long kb = firstNumberKb(trimmed.substring(4));
                            if (kb != null) {
                                values.put(current[0], kb);
                            }
                        }
                    }
                });
        return values;
    }

    private static String capturePidMeminfo(int pid) {
        // --local makes dumpsys collect from /proc directly instead of
        // calling into the target process. Frozen processes and processes
        // in another user (e.g. Snapchat, Secure folder) return only a
        // header without it, leaving their RAM permanently unknown.
        return captureCommand("dumpsys meminfo -s --local " + pid);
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
            if (c == ',') {
                // Thousands separator in dumpsys output, not a digit.
                continue;
            }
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
    public static boolean setBackgroundPaused(Context context, String packageName,
            boolean paused) {
        String command = "cmd appops set " + packageName
                + " RUN_ANY_IN_BACKGROUND " + (paused ? "ignore" : "default");
        if (shizukuGranted()) {
            return runShizuku(command);
        }
        // When Accessibility is the chosen backend, never probe root (a `su`
        // call can surface an authorisation prompt). Only use root when it was
        // already granted in this process.
        boolean accessibility = context != null && isAccessibilityEnabled(context);
        if (accessibility && rootState() != 1) {
            return false;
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
