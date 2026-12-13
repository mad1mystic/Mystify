package com.gree1d.reappzuku.manager;

import com.gree1d.reappzuku.core.CapabilityMatrix;
import com.gree1d.reappzuku.core.App;
import com.gree1d.reappzuku.core.AppPolicyListState;
import com.gree1d.reappzuku.db.AppDatabase;
import com.gree1d.reappzuku.db.AppPolicy;
import com.gree1d.reappzuku.db.AppPolicyDao;
import com.gree1d.reappzuku.core.PackageNameValidator;
import com.gree1d.reappzuku.core.PackageStateSource;
import com.gree1d.reappzuku.core.PrivilegedShell;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Build;
import android.widget.Toast;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.util.DisplayMetrics;
import android.util.LruCache;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.gree1d.reappzuku.utils.AppModel;
import com.gree1d.reappzuku.core.ShellManager;
import com.gree1d.reappzuku.core.ShellBackendState;
import com.gree1d.reappzuku.core.App;
import com.gree1d.reappzuku.R;
import com.gree1d.reappzuku.core.ProtectedApps;
import com.gree1d.reappzuku.utils.BackgroundRestrictionLog;
import com.gree1d.reappzuku.core.ManualOpsMaskPolicy;

import java.util.Locale;
import static com.gree1d.reappzuku.core.PreferenceKeys.*;
import static com.gree1d.reappzuku.core.AppConstants.*;

public class BackgroundAppManager {
    private static final String BACKGROUND_RESTRICTION_OP = "RUN_ANY_IN_BACKGROUND";
    private static final String BG_RUN_RESTRICTION_OP = "RUN_IN_BACKGROUND";
    private static final String FOREGROUND_RESTRICTION_OP = "START_FOREGROUND";
    private static final String SYSTEM_EXEMPT_OP = "SYSTEM_EXEMPT_FROM_POWER_RESTRICTIONS";
    private static final String GET_USAGE_STATS_OP = "GET_USAGE_STATS";
    private static final String WAKE_LOCK_RESTRICTION_OP = "WAKE_LOCK";    
    private static final String OP_SCHEDULE_EXACT_ALARM = "SCHEDULE_EXACT_ALARM";
    private static final String INTERACT_ACROSS_PROFILES_OP = "INTERACT_ACROSS_PROFILES"; 
    private static final String ACCESS_NOTIFICATIONS_OP = "ACCESS_NOTIFICATIONS"; 
    private static final String SYSTEM_EXEMPT_FROM_SUSPENSION_OP = "SYSTEM_EXEMPT_FROM_SUSPENSION";
    private static final String RUN_USER_INITIATED_JOBS_OP = "RUN_USER_INITIATED_JOBS";
    private static final Pattern PACKAGE_NAME_PATTERN = Pattern.compile("[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z0-9_]+)+");
    private static final int STANDBY_BUCKET_RARE = 40;
    private static final int STANDBY_BUCKET_RESTRICTED = 45;

    public static final String[] ALL_OPS = {
        BACKGROUND_RESTRICTION_OP,
        BG_RUN_RESTRICTION_OP,
        FOREGROUND_RESTRICTION_OP,
        SYSTEM_EXEMPT_OP,
        GET_USAGE_STATS_OP,
        WAKE_LOCK_RESTRICTION_OP,
        OP_SCHEDULE_EXACT_ALARM,
        INTERACT_ACROSS_PROFILES_OP,
        ACCESS_NOTIFICATIONS_OP,
        SYSTEM_EXEMPT_FROM_SUSPENSION_OP,
        RUN_USER_INITIATED_JOBS_OP
    };

    public static final String[] MEDIUM_OPS = {
        BACKGROUND_RESTRICTION_OP,
        BG_RUN_RESTRICTION_OP,
        SYSTEM_EXEMPT_OP,
        GET_USAGE_STATS_OP,
        ACCESS_NOTIFICATIONS_OP,
        SYSTEM_EXEMPT_FROM_SUSPENSION_OP
    };

    public static final int[] OP_MIN_SDK = {
        Build.VERSION_CODES.R,                 // BACKGROUND_RESTRICTION_OP        (Android 11+)
        Build.VERSION_CODES.R,                 // BG_RUN_RESTRICTION_OP            (Android 11+)
        Build.VERSION_CODES.R,                 // FOREGROUND_RESTRICTION_OP        (Android 11+)
        Build.VERSION_CODES.UPSIDE_DOWN_CAKE,  // SYSTEM_EXEMPT_OP                 (Android 14+)
        Build.VERSION_CODES.R,                 // GET_USAGE_STATS_OP               (Android 11+)
        Build.VERSION_CODES.R,                 // WAKE_LOCK_RESTRICTION_OP         (Android 11+)
        Build.VERSION_CODES.S,                 // OP_SCHEDULE_EXACT_ALARM          (Android 12+)
        Build.VERSION_CODES.R,                 // INTERACT_ACROSS_PROFILES_OP      (Android 11+)
        Build.VERSION_CODES.S,                 // ACCESS_NOTIFICATIONS_OP          (Android 12+)
        Build.VERSION_CODES.UPSIDE_DOWN_CAKE,  // SYSTEM_EXEMPT_FROM_SUSPENSION_OP (Android 14+)
        Build.VERSION_CODES.UPSIDE_DOWN_CAKE   // RUN_USER_INITIATED_JOBS_OP       (Android 14+)
    };

    public static boolean isOpSupported(int opIndex) {
        if (opIndex < 0 || opIndex >= OP_MIN_SDK.length) return false;
        return Build.VERSION.SDK_INT >= OP_MIN_SDK[opIndex];
    }

    public static boolean isOpSupported(String opName) {
        for (int i = 0; i < ALL_OPS.length; i++) {
            if (ALL_OPS[i].equals(opName)) return isOpSupported(i);
        }
        return false;
    }

    public static int supportedOpsMask() {
        int mask = 0;
        for (int i = 0; i < ALL_OPS.length; i++) {
            if (isOpSupported(i)) mask |= (1 << i);
        }
        return mask;
    }

    public static int filterSupportedMask(int mask) {
        return mask & supportedOpsMask();
    }

    public static int unsupportedMaskOf(int mask) {
        return mask & ~supportedOpsMask();
    }

    public enum RestrictionType { SOFT, MEDIUM, HARD, MANUAL }

    private final Context context;
    private final Handler handler;
    private final ExecutorService executor;
    private final ShellManager shellManager;
    private final PrivilegedShell privilegedShell;
    private final PackageStateSource packageStateSource;
    private final List<AppModel> currentAppsList = new ArrayList<>();
    private boolean showSystemApps = false;
    private boolean showPersistentApps = false;
    private SharedPreferences sharedpreferences;
    private RestrictionsScheduler scheduler;

    private final ExecutorService shellExecutor;
    private boolean background;
    private final LruCache<String, Bitmap> iconCache;

    public BackgroundAppManager(Context context, Handler handler, ExecutorService executor,
            ShellManager shellManager) {
        this(context, handler, executor, executor, shellManager);
    }

    public BackgroundAppManager(Context context, Handler handler, ExecutorService executor,
            ExecutorService shellExecutor, ShellManager shellManager) {
        this.context = context;
        this.handler = handler;
        this.executor = executor;
        this.shellExecutor = shellExecutor;
        this.shellManager = shellManager;
        this.privilegedShell = new PrivilegedShell(shellManager);
        this.packageStateSource = new PackageStateSource(shellManager);
        this.iconCache = ((App) context.getApplicationContext()).getIconCache();
        this.sharedpreferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE);
    }

    private int targetIconSizePx() {
        int densityDpi = context.getResources().getDisplayMetrics().densityDpi;
        if (densityDpi <= DisplayMetrics.DENSITY_MEDIUM) {
            return 48;
        } else if (densityDpi <= DisplayMetrics.DENSITY_HIGH) {
            return 72;
        } else if (densityDpi <= DisplayMetrics.DENSITY_XHIGH) {
            return 96;
        } else if (densityDpi <= DisplayMetrics.DENSITY_XXHIGH) {
            return 144;
        } else {
            return 192;
        }
    }

    private Drawable getCachedIcon(String packageName, ApplicationInfo appInfo, PackageManager packageManager) {
        Bitmap cached = iconCache.get(packageName);
        if (cached != null) {
            return new BitmapDrawable(context.getResources(), cached);
        }
        Drawable fullSize;
        try {
            fullSize = packageManager.getApplicationIcon(appInfo);
        } catch (Exception e) {

            return null;
        }
        Bitmap resized = drawableToScaledBitmap(fullSize, targetIconSizePx());
        if (resized != null) {
            iconCache.put(packageName, resized);
            return new BitmapDrawable(context.getResources(), resized);
        }
        return fullSize;
    }

    private Bitmap drawableToScaledBitmap(Drawable drawable, int targetSizePx) {
        if (drawable == null) return null;
        Bitmap bmp = Bitmap.createBitmap(targetSizePx, targetSizePx, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        drawable.setBounds(0, 0, targetSizePx, targetSizePx);
        drawable.draw(canvas);
        return bmp;
    }

    public void invalidateIconCache(String packageName) {
        iconCache.remove(packageName);
    }

    public void setScheduler(RestrictionsScheduler scheduler) {
        this.scheduler = scheduler;
    }

    private String runPs(String psCommand) {
        return shellManager.runShellCommandAndGetFullOutput(psCommand);
    }

    public boolean supportsBackgroundRestriction() {
        return CapabilityMatrix.hasAndroid11Commands(Build.VERSION.SDK_INT);
    }

    public boolean canApplyBackgroundRestrictionNow() {
        return supportsBackgroundRestriction() && shellManager.isAnyShellReady();
    }


    public void loadBackgroundApps(Consumer<List<AppModel>> callback) {
        executor.execute(() -> {
            List<AppModel> result = new ArrayList<>();
            PackageManager packageManager = context.getPackageManager();
            Map<String, long[]> psAggregated = new HashMap<>();
            Set<String> hiddenApps = getHiddenApps();
            Set<String> whitelistedApps = getWhitelistedApps();
            Set<String> desiredBackgroundRestrictedApps = getBackgroundRestrictedApps();
            BackgroundRestrictionState backgroundRestrictionState = getBackgroundRestrictionState();

            if (shellManager.hasAnyShellPermission()) {
                try {
                    PackageStateSource.Snapshot snapshot = packageStateSource.readRunningProcessesWithRss();
                    if (snapshot.available) {
                        for (PackageStateSource.ProcessSample sample : snapshot.samples) {
                            String packageName = sample.packageName;
                            try {
                                packageManager.getApplicationInfo(packageName, 0);
                                long[] existing = psAggregated.get(packageName);
                                if (existing == null) {
                                    psAggregated.put(packageName, new long[]{sample.rssKb, sample.pid});
                                } else {
                                    existing[0] += sample.rssKb;
                                    if (sample.pid < existing[1]) {
                                        existing[1] = sample.pid;
                                    }
                                }
                            } catch (PackageManager.NameNotFoundException ignored) {
                            }
                        }
                    } else {

                        handler.post(() -> Toast
                                .makeText(context, context.getString(R.string.toast_failed_get_running_apps), Toast.LENGTH_SHORT).show());
                    }
                } catch (Exception e) {

                    handler.post(() -> Toast
                            .makeText(context, context.getString(R.string.toast_error_getting_running_apps, e.getMessage()), Toast.LENGTH_SHORT)
                            .show());
                }
            }

            for (Map.Entry<String, long[]> entry : psAggregated.entrySet()) {
                String packageName = entry.getKey();
                long ramUsage = entry.getValue()[0];
                int pid = (int) entry.getValue()[1];

                try {
                    if (hiddenApps.contains(packageName)) {
                        continue;
                    }

                    boolean isProtected = ProtectedApps.isProtected(context, packageName);
                    ApplicationInfo appInfo = packageManager.getApplicationInfo(packageName, 0);

                    boolean isPersistentApp = (appInfo.flags & ApplicationInfo.FLAG_PERSISTENT) != 0;
                    boolean isSystemApp = (appInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0;

                    if (!showSystemApps && isSystemApp || !showPersistentApps && isPersistentApp) {
                        continue;
                    }

                    AppModel appModel = new AppModel(
                            packageManager.getApplicationLabel(appInfo).toString(),
                            packageName,
                            formatMemorySize(ramUsage),
                            ramUsage,
                            getCachedIcon(packageName, appInfo, packageManager),
                            isSystemApp,
                            isPersistentApp,
                            isProtected);
                    appModel.setPid(pid);

                    appModel.setWhitelisted(whitelistedApps.contains(packageName));
                    applyBackgroundRestrictionState(appModel, desiredBackgroundRestrictedApps, backgroundRestrictionState);
                    result.add(appModel);
                } catch (PackageManager.NameNotFoundException ignored) {
                }
            }

            sortAppList(result, SORT_MODE_DEFAULT);

            handler.post(() -> {
                currentAppsList.clear();
                currentAppsList.addAll(result);
                if (callback != null) {
                    callback.accept(new ArrayList<>(result));
                }
            });
        });
    }

    public void loadBackgroundAppsForMainScreen(Consumer<List<AppModel>> onQuickList, Consumer<List<AppModel>> onFullList) {
        executor.execute(() -> {
            PackageManager packageManager = context.getPackageManager();
            Set<String> hiddenApps = getHiddenApps();
            Set<String> whitelistedApps = getWhitelistedApps();
            Set<String> desiredBackgroundRestrictedApps = getBackgroundRestrictedApps();
            BackgroundRestrictionState backgroundRestrictionState = getBackgroundRestrictionState();

            String currentKeyboard = ProtectedApps.getCurrentKeyboardPackage(context);
            String currentLauncher = ProtectedApps.getCurrentLauncherPackage(context);

            if (!shellManager.isAnyShellReady()) {
                ShellBackendState state = shellManager.getBackendState();

                if (onFullList != null) {
                    handler.post(() -> onFullList.accept(new ArrayList<>(currentAppsList)));
                }
                return;
            }

            if (onQuickList != null) {
                Map<String, Integer> quickPidByPackage = new HashMap<>();
                try {
                    PackageStateSource.Snapshot snapshot = packageStateSource.readRunningProcesses();
                    if (snapshot.available) {
                        for (PackageStateSource.ProcessSample sample : snapshot.samples) {
                            quickPidByPackage.putIfAbsent(sample.packageName, sample.pid);
                        }
                    }
                } catch (Exception e) {

                }

                List<AppModel> quickResult = buildAppModelList(quickPidByPackage, packageManager, hiddenApps,
                        whitelistedApps, desiredBackgroundRestrictedApps, backgroundRestrictionState,
                        currentKeyboard, currentLauncher, /* withRam= */ false);
                sortAppList(quickResult, SORT_MODE_DEFAULT);
                handler.post(() -> onQuickList.accept(new ArrayList<>(quickResult)));
            }

            if (onFullList == null) {
                return;
            }

            Map<String, long[]> psAggregated = new HashMap<>();

            try {

                Map<String, List<Integer>> pidsByPackageForMeminfo = new HashMap<>();
                Map<Integer, Long> psRssByPid = new HashMap<>();
                try {
                    PackageStateSource.Snapshot snapshot = packageStateSource.readRunningProcessesWithRss();
                    if (snapshot.available) {
                        for (PackageStateSource.ProcessSample sample : snapshot.samples) {
                            pidsByPackageForMeminfo.computeIfAbsent(sample.packageName, k -> new ArrayList<>()).add(sample.pid);
                            psRssByPid.put(sample.pid, sample.rssKb);
                        }
                    }
                } catch (Exception e) {

                }

                if (!pidsByPackageForMeminfo.isEmpty()) {
                    int[] allPids = pidsByPackageForMeminfo.values().stream()
                            .flatMap(List::stream)
                            .mapToInt(Integer::intValue)
                            .toArray();

                    List<com.gree1d.reappzuku.core.shell.ProcessMemoryInfo> memInfos =
                            shellManager.getProcessMemoryInfo(allPids);

                    if (!memInfos.isEmpty()) {
                        Map<Integer, Long> pssByPid = new HashMap<>();
                        for (com.gree1d.reappzuku.core.shell.ProcessMemoryInfo info : memInfos) {
                            pssByPid.put(info.pid, info.totalPssKb);
                        }
                        for (Map.Entry<String, List<Integer>> entry : pidsByPackageForMeminfo.entrySet()) {
                            String packageName = entry.getKey();
                            long total = 0;
                            int firstPid = -1;
                            for (int pid : entry.getValue()) {
                                Long pss = pssByPid.get(pid);
                                if (pss != null) {
                                    total += pss;
                                    if (firstPid == -1) firstPid = pid;
                                } else {
                                    Long rss = psRssByPid.get(pid);
                                    if (rss != null) {
                                        total += rss;
                                        if (firstPid == -1) firstPid = pid;

                                    }
                                }
                            }
                            if (firstPid != -1) {
                                psAggregated.put(packageName, new long[]{total, firstPid});
                            }
                        }
                    }
                }

                if (psAggregated.isEmpty()) {

                    PackageStateSource.Snapshot snapshot = packageStateSource.readRunningProcessesWithRss();
                    if (snapshot.available) {
                        for (PackageStateSource.ProcessSample sample : snapshot.samples) {
                            String packageName = sample.packageName;
                            try {
                                packageManager.getApplicationInfo(packageName, 0);
                                long[] existing = psAggregated.get(packageName);
                                if (existing == null) {
                                    psAggregated.put(packageName, new long[]{sample.rssKb, sample.pid});
                                } else {
                                    existing[0] += sample.rssKb;
                                    if (sample.pid < existing[1]) {
                                        existing[1] = sample.pid;
                                    }
                                }
                            } catch (PackageManager.NameNotFoundException ignored) {
                            }
                        }
                    } else {
                        ShellBackendState state = shellManager.getBackendState();
                        if (state.isReady()) {
                            handler.post(() -> Toast.makeText(context,
                                    context.getString(R.string.toast_failed_get_running_apps),
                                    Toast.LENGTH_SHORT).show());
                        }
                    }
                }

            } catch (Exception e) {

                handler.post(() -> Toast
                        .makeText(context, context.getString(R.string.toast_error_getting_running_apps, e.getMessage()), Toast.LENGTH_SHORT)
                        .show());
            }

            List<AppModel> result = new ArrayList<>();
            for (Map.Entry<String, long[]> entry : psAggregated.entrySet()) {
                String packageName = entry.getKey();
                long ramUsage = entry.getValue()[0];
                int pid = (int) entry.getValue()[1];

                try {
                    if (hiddenApps.contains(packageName)) {
                        continue;
                    }

                    boolean isProtected = ProtectedApps.isProtected(packageName, currentKeyboard, currentLauncher);
                    ApplicationInfo appInfo = packageManager.getApplicationInfo(packageName, 0);

                    boolean isPersistentApp = (appInfo.flags & ApplicationInfo.FLAG_PERSISTENT) != 0;
                    boolean isSystemApp = (appInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0;

                    if (!showSystemApps && isSystemApp || !showPersistentApps && isPersistentApp) {
                        continue;
                    }

                    AppModel appModel = new AppModel(
                            packageManager.getApplicationLabel(appInfo).toString(),
                            packageName,
                            formatMemorySize(ramUsage),
                            ramUsage,
                            getCachedIcon(packageName, appInfo, packageManager),
                            isSystemApp,
                            isPersistentApp,
                            isProtected);
                    appModel.setPid(pid);

                    appModel.setWhitelisted(whitelistedApps.contains(packageName));
                    applyBackgroundRestrictionState(appModel, desiredBackgroundRestrictedApps, backgroundRestrictionState);
                    result.add(appModel);
                } catch (PackageManager.NameNotFoundException ignored) {
                }
            }

            sortAppList(result, SORT_MODE_DEFAULT);

            handler.post(() -> {
                currentAppsList.clear();
                currentAppsList.addAll(result);
                onFullList.accept(new ArrayList<>(result));
            });
        });
    }

    private List<AppModel> buildAppModelList(Map<String, Integer> pidByPackage, PackageManager packageManager,
            Set<String> hiddenApps, Set<String> whitelistedApps, Set<String> desiredBackgroundRestrictedApps,
            BackgroundRestrictionState backgroundRestrictionState, String currentKeyboard, String currentLauncher,
            boolean withRam) {
        List<AppModel> result = new ArrayList<>();
        for (Map.Entry<String, Integer> entry : pidByPackage.entrySet()) {
            String packageName = entry.getKey();
            int pid = entry.getValue();
            try {
                if (hiddenApps.contains(packageName)) {
                    continue;
                }

                boolean isProtected = ProtectedApps.isProtected(packageName, currentKeyboard, currentLauncher);
                ApplicationInfo appInfo = packageManager.getApplicationInfo(packageName, 0);

                boolean isPersistentApp = (appInfo.flags & ApplicationInfo.FLAG_PERSISTENT) != 0;
                boolean isSystemApp = (appInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0;

                if (!showSystemApps && isSystemApp || !showPersistentApps && isPersistentApp) {
                    continue;
                }

                AppModel appModel = new AppModel(
                        packageManager.getApplicationLabel(appInfo).toString(),
                        packageName,
                        withRam ? formatMemorySize(0) : "-",
                        0,
                        getCachedIcon(packageName, appInfo, packageManager),
                        isSystemApp,
                        isPersistentApp,
                        isProtected);
                appModel.setPid(pid);

                appModel.setWhitelisted(whitelistedApps.contains(packageName));
                applyBackgroundRestrictionState(appModel, desiredBackgroundRestrictedApps, backgroundRestrictionState);
                result.add(appModel);
            } catch (PackageManager.NameNotFoundException ignored) {
            }
        }
        return result;
    }


    public void loadBackgroundRestrictionApps(Consumer<List<AppModel>> callback) {
        shellExecutor.execute(() -> {
            PackageManager pm = context.getPackageManager();
            List<ApplicationInfo> packages = pm.getInstalledApplications(PackageManager.GET_META_DATA);
            Set<String> desiredPackages = getBackgroundRestrictedApps();
            BackgroundRestrictionState state = getBackgroundRestrictionState();
            List<AppModel> result = new ArrayList<>();
            for (ApplicationInfo appInfo : packages) {
                String packageName = appInfo.packageName;
                if (packageName.equals(context.getPackageName())) {
                    continue;
                }

                AppModel model = new AppModel(
                        pm.getApplicationLabel(appInfo).toString(),
                        packageName,
                        "-",
                        0,
                        getCachedIcon(packageName, appInfo, pm),
                        (appInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0,
                        (appInfo.flags & ApplicationInfo.FLAG_PERSISTENT) != 0,
                        ProtectedApps.isProtected(context, packageName));
                applyBackgroundRestrictionState(model, desiredPackages, state);
                result.add(model);
            }

            Collections.sort(result, (a, b) -> a.getAppName().compareToIgnoreCase(b.getAppName()));



            handler.post(() -> callback.accept(result));
        });
    }

    public void loadAllApps(Consumer<List<AppModel>> callback) {
        executor.execute(() -> {
            PackageManager pm = context.getPackageManager();
            List<ApplicationInfo> packages = pm.getInstalledApplications(PackageManager.GET_META_DATA);
            List<AppModel> allApps = new ArrayList<>();
            for (ApplicationInfo appInfo : packages) {
                if (appInfo.packageName.equals(context.getPackageName())) {
                    continue;
                }
                boolean isSystem = (appInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
                boolean isPersistent = (appInfo.flags & ApplicationInfo.FLAG_PERSISTENT) != 0;
                allApps.add(new AppModel(
                        pm.getApplicationLabel(appInfo).toString(),
                        appInfo.packageName,
                        "-",
                        0,
                        pm.getApplicationIcon(appInfo),
                        isSystem,
                        isPersistent,
                        ProtectedApps.isProtected(context, appInfo.packageName)));
            }
            Collections.sort(allApps, (a1, a2) -> a1.getAppName().compareToIgnoreCase(a2.getAppName()));
            handler.post(() -> callback.accept(allApps));
        });
    }

    public void updateRunningState(List<AppModel> apps, Runnable onComplete) {
        if (!shellManager.isAnyShellReady()) {
            if (onComplete != null) handler.post(onComplete);
            return;
        }

        executor.execute(() -> {
            String psOutput = runPs("ps -A -o pid,rss,name | grep '\\.' | grep -v '[-:@]'");

            Map<String, long[]> runningMap = new HashMap<>();
            if (psOutput != null) {
                try (BufferedReader reader = new BufferedReader(new StringReader(psOutput))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        String[] parts = line.trim().split("\\s+");
                        if (parts.length >= 3) {
                            String packageName = parts[2].trim();
                            try {
                                long ramUsage = Long.parseLong(parts[1].trim());
                                int pid = Integer.parseInt(parts[0].trim());
                                runningMap.put(packageName, new long[]{ramUsage, pid});
                            } catch (NumberFormatException e) {

                            }
                        }
                    }
                } catch (Exception e) {

                }
            }

            for (AppModel app : apps) {
                if (runningMap.containsKey(app.getPackageName())) {
                    long[] vals = runningMap.get(app.getPackageName());
                    app.setAppRamBytes(vals[0]);
                    app.setAppRam(formatMemorySize(vals[0]));
                    app.setPid((int) vals[1]);
                } else {
                    app.setAppRamBytes(0);
                    app.setAppRam("-");
                    app.setPid(-1);
                }
            }

            if (onComplete != null) handler.post(onComplete);
        });
    }

    public void sortAppList(List<AppModel> apps, int sortMode) {
        if (apps == null || apps.isEmpty()) {
            return;
        }

        Comparator<AppModel> byMode;
        switch (sortMode) {
            case SORT_MODE_RAM_DESC:
                byMode = (a1, a2) -> Long.compare(a2.getAppRamBytes(), a1.getAppRamBytes());
                break;
            case SORT_MODE_RAM_ASC:
                byMode = (a1, a2) -> Long.compare(a1.getAppRamBytes(), a2.getAppRamBytes());
                break;
            case SORT_MODE_CPU_DESC:
                byMode = (a1, a2) -> Float.compare(
                        parseCpuValue(a2.getCpuUsage()),
                        parseCpuValue(a1.getCpuUsage()));
                break;
            case SORT_MODE_CPU_ASC:
                byMode = (a1, a2) -> Float.compare(
                        parseCpuValue(a1.getCpuUsage()),
                        parseCpuValue(a2.getCpuUsage()));
                break;
            case SORT_MODE_NAME_ASC:
                byMode = (a1, a2) -> a1.getAppName().compareToIgnoreCase(a2.getAppName());
                break;
            case SORT_MODE_NAME_DESC:
                byMode = (a1, a2) -> a2.getAppName().compareToIgnoreCase(a1.getAppName());
                break;
            case SORT_MODE_DEFAULT:
            default:
                byMode = Comparator.comparing(AppModel::isSystemApp)
                        .thenComparing(AppModel::isPersistentApp)
                        .thenComparing(a -> a.getAppName().toLowerCase(Locale.getDefault()));
                break;
        }

        // Protected (locked) apps always sit below the running apps, in every
        // sort mode. Within each group the chosen mode still applies.
        Collections.sort(apps,
                Comparator.comparing((AppModel a) -> isProtectedForSort(a))
                        .thenComparing(byMode));
    }

    /** Matches the lock shown in the list: protected flag or protected policy status. */
    private static boolean isProtectedForSort(AppModel app) {
        return app.isProtected()
                || app.getPolicyListStatus() == AppPolicyListState.STATUS_PROTECTED;
    }

    private float parseCpuValue(String cpuUsage) {
        if (cpuUsage == null || cpuUsage.isEmpty()) return 0f;
        try {
            return Float.parseFloat(cpuUsage.replace("CPU:", "").replace("%", "").replace(",", ".").trim());
        } catch (NumberFormatException e) {
            return 0f;
        }
    }

    public void clearCaches(Runnable onComplete) {
        if (!shellManager.hasAnyShellPermission()) {
            if (onComplete != null)
                handler.post(onComplete);
            return;
        }

        executor.execute(() -> {
            shellManager.runShellCommand("pm trim-caches 4096G", () -> {
                Toast.makeText(context, context.getString(R.string.toast_caches_cleared), Toast.LENGTH_SHORT).show();
                if (onComplete != null)
                    onComplete.run();
            }, () -> {
                Toast.makeText(context, context.getString(R.string.toast_failed_clear_caches), Toast.LENGTH_SHORT).show();
                if (onComplete != null)
                    onComplete.run();
            });
        });
    }

    public void setShowSystemApps(boolean show) {
        this.showSystemApps = show;
    }

    public void setShowPersistentApps(boolean show) {
        this.showPersistentApps = show;
    }


    public void setBackgroundRestricted(String packageName, boolean restricted, Runnable onComplete) {
        Set<String> targetPackages = getBackgroundRestrictedApps();
        if (restricted) {
            targetPackages.add(packageName);
            // An explicit request always applies, also when the stored state claims it is applied.
            saveAppliedRestrictionSignature(packageName, null);
        } else {
            targetPackages.remove(packageName);
        }
        // An explicit removal also lifts a restriction that was set outside this app.
        applyBackgroundRestriction(targetPackages, null,
                restricted ? Collections.emptySet() : Collections.singleton(packageName), onComplete);
    }

    /**
     * Executes the restriction level stored in an app policy. Safe to call from
     * any thread; does nothing when the level is already the target state.
     */
    public static void applyPolicyRestriction(Context context, String packageName, int policyLevel) {
        applyPolicyRestriction(context, packageName, policyLevel, false);
    }

    /**
     * @param background true when no user action is in front: no toast, no
     *                   permission prompt and no force-stop of the app
     */
    public static void applyPolicyRestriction(Context context, String packageName, int policyLevel,
            boolean background) {
        App app = (App) context.getApplicationContext();
        Handler main = new Handler(android.os.Looper.getMainLooper());
        main.post(() -> {
            BackgroundAppManager manager = new BackgroundAppManager(
                    app, main, app.getSharedExecutor(), app.getShellExecutor(), app.getShellManager());
            manager.background = background;
            RestrictionType type = RestrictionDeltaPolicy.typeForLevel(policyLevel);
            if (storedRestrictionLevel(app, packageName)
                    == RestrictionDeltaPolicy.policyLevel(type != null, type)) {
                return;
            }
            if (type != null) manager.setRestrictionType(packageName, type);
            manager.setBackgroundRestricted(packageName, type != null, null);
        });
    }

    /**
     * The legacy restriction screens write the preference sets. Explicit app
     * policies follow them, so the policy editor never shows or re-applies a
     * level the user has since changed elsewhere.
     */
    private void syncExplicitPoliciesWithRestrictionSets() {
        AppPolicyDao dao = AppDatabase.getInstance(context).appPolicyDao();
        for (AppPolicy policy : dao.getAll()) {
            if (policy.source != AppPolicy.SOURCE_EXPLICIT) continue;
            int level = storedRestrictionLevel(context, policy.packageName);
            if (policy.backgroundRestriction == level) continue;
            // Single-column update: a concurrent editor save keeps its other fields.
            dao.updateExplicitRestriction(policy.packageName, level, System.currentTimeMillis());
        }
    }

    /** The restriction level the preference sets hold for an app, as an app policy value. */
    public static int storedRestrictionLevel(Context context, String packageName) {
        SharedPreferences prefs = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE);
        RestrictionType type =
                contains(prefs, KEY_MANUAL_RESTRICTION_APPS, packageName) ? RestrictionType.MANUAL
                : contains(prefs, KEY_HARD_RESTRICTION_APPS, packageName) ? RestrictionType.HARD
                : contains(prefs, KEY_MEDIUM_RESTRICTION_APPS, packageName) ? RestrictionType.MEDIUM
                : RestrictionType.SOFT;
        return RestrictionDeltaPolicy.policyLevel(
                contains(prefs, KEY_AUTOSTART_DISABLED_APPS, packageName), type);
    }

    private static boolean contains(SharedPreferences prefs, String setKey, String packageName) {
        return prefs.getStringSet(setKey, Collections.emptySet()).contains(packageName);
    }

    private void stopAfterRestriction(String packageName) {
        if (background) return;
        privilegedShell.forceStopPackage(packageName);
    }

    public void applyBackgroundRestriction(Set<String> targetPackages, Runnable onComplete) {
        applyBackgroundRestriction(targetPackages, null, onComplete);
    }


    public void applyBackgroundRestriction(Set<String> targetPackages, Set<String> hardPackages, Runnable onComplete) {
        applyBackgroundRestriction(targetPackages, hardPackages, Collections.emptySet(), onComplete);
    }

    private void applyBackgroundRestriction(Set<String> targetPackages, Set<String> hardPackages,
            Set<String> explicitlyRemoved, Runnable onComplete) {
        Set<String> desiredPackages = sanitizeBackgroundRestrictionTargets(targetPackages);
        Set<String> previouslyDesired = getBackgroundRestrictedApps();

        saveBackgroundRestrictedApps(desiredPackages);

        if (hardPackages != null) {
            Set<String> sanitizedHard = new HashSet<>(hardPackages);
            sanitizedHard.retainAll(desiredPackages);
            saveHardRestrictedApps(sanitizedHard);

        } else {
            Set<String> existingHard = getHardRestrictedApps();
            existingHard.retainAll(desiredPackages);
            saveHardRestrictedApps(existingHard);

        }

        Set<String> existingMedium = getMediumRestrictedApps();
        existingMedium.retainAll(desiredPackages);
        saveMediumRestrictedApps(existingMedium);
        shellExecutor.execute(this::syncExplicitPoliciesWithRestrictionSets);



        if (!supportsBackgroundRestriction()) {
            BackgroundRestrictionLog.log(context, null, "apply", "skipped", "Android 11+ required");

            if (!background) {
                Toast.makeText(context, context.getString(R.string.toast_bg_restriction_requires_android11), Toast.LENGTH_SHORT).show();
            }
            if (onComplete != null) {
                handler.post(onComplete);
            }
            return;
        }
        if (!shellManager.hasAnyShellPermission()) {
            BackgroundRestrictionLog.log(context, null, "apply", "failed", "No Root or Shizuku permission available");

            if (!background) shellManager.checkShellPermissions();
            if (onComplete != null) {
                handler.post(onComplete);
            }
            return;
        }

        shellExecutor.execute(() -> {
            WronglyAllowedOpsRepair.runOnce(context, shellManager);
            Map<String, String> appliedSignatures = getAppliedRestrictionSignatures();
            Set<String> packagesToAllow;
            boolean tracked = sharedpreferences.getBoolean(KEY_APPLIED_RESTRICTION_TRACKED, false);
            if (tracked) {
                packagesToAllow = RestrictionDeltaPolicy.packagesToLift(
                        previouslyDesired, appliedSignatures.keySet(), explicitlyRemoved, desiredPackages);
            } else {
                BackgroundRestrictionState live = getBackgroundRestrictionState();
                packagesToAllow = RestrictionDeltaPolicy.packagesToLiftUntracked(
                        live.restrictedPackages, previouslyDesired, explicitlyRemoved, desiredPackages);
                tracked = live.querySucceeded;
            }

            boolean success = true;
            for (String packageName : packagesToAllow) {
                int[] opsCount = liftRestrictedOps(packageName);
                resetBucket(packageName);
                restoreBatteryWhitelist(packageName);
                if (opsCount[0] == 0) success = false;
                if (RestrictionDeltaPolicy.liftCompleted(opsCount, isInstalled(packageName))) {
                    saveAppliedRestrictionSignature(packageName, null);
                }
                logRestrictionResult(packageName, "allow", null, null, opsCount);
            }

            Set<String> hardSet = getHardRestrictedApps();
            Set<String> mediumSet = getMediumRestrictedApps();
            Set<String> manualSet = getManualRestrictedApps();


            Set<String> changedPackages = new HashSet<>();
            for (String packageName : desiredPackages) {
                String signature = RestrictionDeltaPolicy.signature(
                        manualSet.contains(packageName) ? RestrictionType.MANUAL
                                : hardSet.contains(packageName) ? RestrictionType.HARD
                                : mediumSet.contains(packageName) ? RestrictionType.MEDIUM
                                : RestrictionType.SOFT,
                        getManualOpsMask(packageName), getManualBucket(packageName),
                        getManualWhitelistRemoval(packageName));
                if (!RestrictionDeltaPolicy.needsApply(appliedSignatures.get(packageName), signature)) {
                    continue;
                }
                changedPackages.add(packageName);
                // Forget the old signature first; it is stored again once the new state is applied.
                saveAppliedRestrictionSignature(packageName, null);

                liftRestrictedOps(packageName);
                resetBucket(packageName);
                restoreBatteryWhitelist(packageName);

                int[] opsCount;
                boolean bucketOk = true;
                boolean whitelistOk = true;
                String action;
                Integer bucket = null;
                if (manualSet.contains(packageName)) {
                    action = "reapply-manual";
                    opsCount = applyManualOps(packageName, getManualOpsMask(packageName), "ignore");
                    bucket = getManualBucket(packageName);
                    if (bucket != 0) bucketOk = applyBucket(packageName, bucket);
                    if (getManualWhitelistRemoval(packageName)) {
                        whitelistOk = applyBatteryWhitelistRemoval(packageName);
                    }
                } else if (hardSet.contains(packageName)) {
                    action = "reapply-hard";
                    opsCount = applyAllHardOps(packageName, "ignore");
                    bucket = STANDBY_BUCKET_RESTRICTED;
                    bucketOk = applyBucket(packageName, bucket);
                    whitelistOk = applyBatteryWhitelistRemoval(packageName);
                } else if (mediumSet.contains(packageName)) {
                    action = "reapply-medium";
                    opsCount = applyMediumOps(packageName, "ignore");
                    bucket = STANDBY_BUCKET_RARE;
                    bucketOk = applyBucket(packageName, bucket);
                } else {
                    ShellManager.ShellResult restrictResult = privilegedShell.setAppOp(
                            packageName, BACKGROUND_RESTRICTION_OP, PrivilegedShell.AppOpMode.IGNORE);
                    logRestrictionResult(packageName, "reapply-soft", restrictResult, null);
                    if (!restrictResult.succeeded()) {
                        success = false;
                        continue;
                    }
                    stopAfterRestriction(packageName);
                    saveAppliedRestrictionSignature(packageName, signature);
                    continue;
                }
                stopAfterRestriction(packageName);
                if (opsCount[0] == 0) success = false;
                if (RestrictionDeltaPolicy.applySucceeded(opsCount, bucketOk, whitelistOk)) {
                    saveAppliedRestrictionSignature(packageName, signature);
                }
                logRestrictionResult(packageName, action, null, null, opsCount, bucket);
            }
            if (tracked) {
                sharedpreferences.edit().putBoolean(KEY_APPLIED_RESTRICTION_TRACKED, true).apply();
            }

            BackgroundRestrictionState actualState = getBackgroundRestrictionState();
            for (String packageName : packagesToAllow) {
                logRestrictionVerification(packageName, "allow", actualState, false);
            }
            for (String packageName : changedPackages) {
                String verifyAction = manualSet.contains(packageName) ? "reapply-manual"
                        : hardSet.contains(packageName) ? "reapply-hard"
                        : mediumSet.contains(packageName) ? "reapply-medium" : "reapply-soft";
                logRestrictionVerification(packageName, verifyAction, actualState, true);
            }

            final boolean finalSuccess = success;
            handler.post(() -> {
                if (!background) {
                    Toast.makeText(context,
                            finalSuccess ? context.getString(R.string.bg_manager_restriction_applied)
                                    : context.getString(R.string.toast_bg_restriction_changes_partial),
                            Toast.LENGTH_SHORT).show();
                }
                if (onComplete != null) {
                    onComplete.run();
                }
            });
        });
    }

    public void reapplySavedBackgroundRestrictions(Runnable onComplete) {
        Set<String> desired = sanitizeBackgroundRestrictionTargets(getBackgroundRestrictedApps());
        Set<String> hard = getHardRestrictedApps();
        Set<String> medium = getMediumRestrictedApps();
        Set<String> manual = getManualRestrictedApps();

        if (desired.isEmpty()) {
            BackgroundRestrictionLog.log(context, null, "reapply", "skipped", "No saved restrictions");

            if (onComplete != null) handler.post(onComplete);
            return;
        }
        if (!supportsBackgroundRestriction()) {
            BackgroundRestrictionLog.log(context, null, "reapply", "skipped", "Android 11+ required");

            if (onComplete != null) handler.post(onComplete);
            return;
        }
        if (!shellManager.hasAnyShellPermission()) {
            BackgroundRestrictionLog.log(context, null, "reapply", "failed", "No shell permission");

            if (onComplete != null) handler.post(onComplete);
            return;
        }

        shellExecutor.execute(() -> {
            boolean success = true;
            for (String packageName : desired) {
                if (scheduler != null && scheduler.isProtected(packageName, RestrictionsScheduler.PROTECT_BG_RESTRICTIONS)) {

                    continue;
                }

                if (manual.contains(packageName)) {
                    int opsMask = getManualOpsMask(packageName);
                    int[] opsCount = applyManualOps(packageName, opsMask, "ignore");
                    int manualBucket = getManualBucket(packageName);
                    if (manualBucket != 0) applyBucket(packageName, manualBucket);
                    if (getManualWhitelistRemoval(packageName)) applyBatteryWhitelistRemoval(packageName);
                    if (opsCount[0] == 0) success = false;
                    logRestrictionResult(packageName, "reapply-manual", null, null, opsCount, manualBucket);
                } else if (hard.contains(packageName)) {
                    int[] opsCount = applyAllHardOps(packageName, "ignore");
                    applyBucket(packageName, STANDBY_BUCKET_RESTRICTED);
                    applyBatteryWhitelistRemoval(packageName);
                    if (opsCount[0] == 0) success = false;
                    logRestrictionResult(packageName, "reapply-hard", null, null, opsCount, STANDBY_BUCKET_RESTRICTED);
                } else if (medium.contains(packageName)) {
                    int[] opsCount = applyMediumOps(packageName, "ignore");
                    applyBucket(packageName, STANDBY_BUCKET_RARE);
                    if (opsCount[0] == 0) success = false;
                    logRestrictionResult(packageName, "reapply-medium", null, null, opsCount, STANDBY_BUCKET_RARE);
                } else {
                    ShellManager.ShellResult result = privilegedShell.setAppOp(
                            packageName, BACKGROUND_RESTRICTION_OP, PrivilegedShell.AppOpMode.IGNORE);
                    if (!result.succeeded()) success = false;
                    logRestrictionResult(packageName, "reapply-soft", result, null);
                }

                BackgroundRestrictionState actualState = getBackgroundRestrictionState();
                String action = manual.contains(packageName) ? "reapply-manual"
                        : hard.contains(packageName) ? "reapply-hard"
                        : medium.contains(packageName) ? "reapply-medium" : "reapply-soft";
                logRestrictionVerification(packageName, action, actualState, true);
            }

            final boolean finalSuccess = success;
            handler.post(() -> {
                Toast.makeText(context,
                        finalSuccess ? context.getString(R.string.bg_manager_restrictions_reapplied)
                                : context.getString(R.string.bg_manager_restrictions_reapply_partial),
                        Toast.LENGTH_SHORT).show();
                if (onComplete != null) onComplete.run();
            });
        });
    }

    public void setRestrictionType(String packageName, RestrictionType type) {
        Set<String> hardSet = getHardRestrictedApps();
        Set<String> mediumSet = getMediumRestrictedApps();
        Set<String> manualSet = getManualRestrictedApps();

        hardSet.remove(packageName);
        mediumSet.remove(packageName);
        manualSet.remove(packageName);

        switch (type) {
            case HARD:
                hardSet.add(packageName);
                break;
            case MEDIUM:
                mediumSet.add(packageName);
                break;
            case MANUAL:
                manualSet.add(packageName);
                break;
            case SOFT:
            default:
                break;
        }

        saveHardRestrictedApps(hardSet);
        saveMediumRestrictedApps(mediumSet);
        saveManualRestrictedApps(manualSet);
    }


    public void setRestrictionType(String packageName, boolean hard) {
        setRestrictionType(packageName, hard ? RestrictionType.HARD : RestrictionType.SOFT);
    }

    public RestrictionType getRestrictionType(String packageName) {
        if (getManualRestrictedApps().contains(packageName)) return RestrictionType.MANUAL;
        if (getHardRestrictedApps().contains(packageName)) return RestrictionType.HARD;
        if (getMediumRestrictedApps().contains(packageName)) return RestrictionType.MEDIUM;
        return RestrictionType.SOFT;
    }


    private boolean applyBucket(String packageName, int bucket) {
        boolean ok = privilegedShell.setStandbyBucket(
                packageName, PrivilegedShell.StandbyBucket.fromLegacyValue(bucket)).succeeded();

        return ok;
    }

    private boolean resetBucket(String packageName) {
        boolean ok = privilegedShell.setStandbyBucket(
                packageName, PrivilegedShell.StandbyBucket.ACTIVE).succeeded();

        return ok;
    }

    int[] applyMediumOps(String packageName, String mode) {

        int ok = 0, fail = 0;
        int succeededMask = 0;
        int failedMask = 0;
        int appliedMask = 0;
        int skippedMask = 0;
        for (int i = 0; i < ALL_OPS.length; i++) {
            boolean isMediumOp = false;
            for (String medOp : MEDIUM_OPS) {
                if (ALL_OPS[i].equals(medOp)) { isMediumOp = true; break; }
            }
            if (!isMediumOp) continue;
            if (!isOpSupported(i)) {
                skippedMask |= (1 << i);

                continue;
            }
            appliedMask |= (1 << i);
            boolean succeeded = privilegedShell.setAppOp(packageName, ALL_OPS[i],
                    PrivilegedShell.AppOpMode.fromShellValue(mode))
                    .succeeded();
            if (succeeded) {
                ok++;
                succeededMask |= (1 << i);

            } else {
                fail++;
                failedMask |= (1 << i);

            }
        }

        if ("ignore".equals(mode)) {
            saveAppliedOpsMask(packageName, succeededMask);
        } else {
            clearAppliedOpsMask(packageName);
        }
        return new int[]{ok, fail, failedMask, appliedMask, skippedMask};
    }

    /**
     * Takes a restriction off: every managed operation that is "ignore" for
     * the app now goes back to its default. Earlier versions set all of them
     * to "allow", which exempted the app from power restrictions and from
     * suspension. An operation that is not "ignore" is left alone, so a usage
     * access the user granted survives a change of level.
     *
     * @return operations set and failed; a lift with nothing left to reset counts as one set
     */
    int[] liftRestrictedOps(String packageName) {
        if (!PACKAGE_NAME_PATTERN.matcher(packageName).matches()) return new int[]{0, 1};
        StringBuilder command = new StringBuilder();
        for (int i = 0; i < ALL_OPS.length; i++) {
            if (!isOpSupported(i)) continue;
            command.append("echo ").append(ALL_OPS[i]).append("=$(cmd appops get --user current ")
                    .append(packageName).append(' ').append(ALL_OPS[i]).append(" | tr '\\n' ' '); ");
        }
        String output = shellManager.runShellCommandAndGetFullOutput(command.toString());
        clearAppliedOpsMask(packageName);
        if (output == null) return new int[]{0, 1};
        int ok = 0, fail = 0;
        for (String op : RestrictionDeltaPolicy.opsInMode(output, "ignore")) {
            if (privilegedShell.setAppOp(packageName, op, PrivilegedShell.AppOpMode.DEFAULT).succeeded()) {
                ok++;
            } else {
                fail++;
            }
        }
        return new int[]{fail == 0 ? Math.max(ok, 1) : ok, fail};
    }

    int[] applyAllHardOps(String packageName, String mode) {

        int ok = 0, fail = 0;
        int succeededMask = 0;
        int failedMask = 0;
        int skippedMask = 0;
        for (int i = 0; i < ALL_OPS.length; i++) {
            if (!isOpSupported(i)) {
                skippedMask |= (1 << i);

                continue;
            }
            boolean succeeded = privilegedShell.setAppOp(packageName, ALL_OPS[i],
                    PrivilegedShell.AppOpMode.fromShellValue(mode))
                    .succeeded();
            if (succeeded) {
                ok++;
                succeededMask |= (1 << i);

            } else {
                fail++;
                failedMask |= (1 << i);

            }
        }

        if ("ignore".equals(mode)) {
            saveAppliedOpsMask(packageName, succeededMask);
        } else {
            clearAppliedOpsMask(packageName);
        }
        return new int[]{ok, fail, failedMask, succeededMask, skippedMask};
    }


    int[] applyManualOps(String packageName, int opsMask, String mode) {
        int boundedOpsMask = ManualOpsMaskPolicy.sanitize(opsMask, ALL_OPS.length);


        int ok = 0, fail = 0;
        int succeededMask = 0;
        int failedMask = 0;
        int skippedMask = 0;
        for (int i = 0; i < ALL_OPS.length; i++) {
            if ((boundedOpsMask & (1 << i)) == 0) {

                continue;
            }
            if (!isOpSupported(i)) {
                skippedMask |= (1 << i);

                continue;
            }
            boolean succeeded = privilegedShell.setAppOp(packageName, ALL_OPS[i],
                    PrivilegedShell.AppOpMode.fromShellValue(mode))
                    .succeeded();
            if (succeeded) {
                ok++;
                succeededMask |= (1 << i);

            } else {
                fail++;
                failedMask |= (1 << i);

            }
        }

        if ("ignore".equals(mode)) {
            saveAppliedOpsMask(packageName, succeededMask);
        } else {
            clearAppliedOpsMask(packageName);
        }
        return new int[]{ok, fail, failedMask, boundedOpsMask, skippedMask};
    }


    public String liftRestrictionsForScheduler(String packageName) {
        if (!getBackgroundRestrictedApps().contains(packageName)) return "skipped";
        RestrictionType type = getRestrictionType(packageName);
        boolean bucketSucceeded = resetBucket(packageName);
        boolean whitelistSucceeded = restoreBatteryWhitelist(packageName);
        int[] counts;
        switch (type) {
            case HARD:
                counts = applyAllHardOps(packageName, "default");
                break;
            case MEDIUM:
                counts = applyMediumOps(packageName, "default");
                break;
            case MANUAL:
                int opsMask = getManualOpsMask(packageName);
                counts = applyManualOps(packageName, opsMask, "default");
                break;
            case SOFT:
            default:
                boolean ok = privilegedShell.setAppOp(
                        packageName, BACKGROUND_RESTRICTION_OP, PrivilegedShell.AppOpMode.DEFAULT).succeeded();
                counts = ok ? new int[]{1, 0} : new int[]{0, 1};
                break;
        }
        return SchedulerRestrictionOutcomePolicy.fromCounts(
                counts, bucketSucceeded, whitelistSucceeded);
    }


    public String restoreRestrictionsForScheduler(String packageName) {
        if (!getBackgroundRestrictedApps().contains(packageName)) return "skipped";
        RestrictionType type = getRestrictionType(packageName);
        boolean bucketSucceeded = true;
        boolean whitelistSucceeded = true;
        int[] counts;
        switch (type) {
            case HARD:
                counts = applyAllHardOps(packageName, "ignore");
                bucketSucceeded = applyBucket(packageName, STANDBY_BUCKET_RESTRICTED);
                whitelistSucceeded = applyBatteryWhitelistRemoval(packageName);
                break;
            case MEDIUM:
                counts = applyMediumOps(packageName, "ignore");
                bucketSucceeded = applyBucket(packageName, STANDBY_BUCKET_RARE);
                break;
            case MANUAL:
                int opsMask = getManualOpsMask(packageName);
                counts = applyManualOps(packageName, opsMask, "ignore");
                int manualBucket = getManualBucket(packageName);
                if (manualBucket != 0) {
                    bucketSucceeded = applyBucket(packageName, manualBucket);
                }
                if (getManualWhitelistRemoval(packageName)) {
                    whitelistSucceeded = applyBatteryWhitelistRemoval(packageName);
                }
                break;
            case SOFT:
            default:
                boolean ok = privilegedShell.setAppOp(
                        packageName, BACKGROUND_RESTRICTION_OP, PrivilegedShell.AppOpMode.IGNORE).succeeded();
                counts = ok ? new int[]{1, 0} : new int[]{0, 1};
                break;
        }
        return SchedulerRestrictionOutcomePolicy.fromCounts(
                counts, bucketSucceeded, whitelistSucceeded);
    }


    /** An unavailable shell response is unknown, not evidence of absence. */
    private Boolean isInBatteryWhitelist(String packageName) {
        String output = shellManager.runShellCommandAndGetFullOutput("dumpsys deviceidle whitelist");
        if (output == null || output.trim().isEmpty()) return null;
        for (String line : output.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("user,") && trimmed.contains("," + packageName + ",")) {
                return true;
            }
        }
        return false;
    }

    private boolean applyBatteryWhitelistRemoval(String packageName) {
        Boolean whitelisted = isInBatteryWhitelist(packageName);
        if (whitelisted == null) return false;
        if (!whitelisted) return true;
        ShellManager.ShellResult result = privilegedShell.updateDeviceIdleWhitelist(
                packageName, PrivilegedShell.DeviceIdleWhitelistAction.REMOVE);
        if (!result.succeeded()) return false;
        Set<String> removed = getBatteryWhitelistRemoved();
        removed.add(packageName);
        saveBatteryWhitelistRemoved(removed);
        BackgroundRestrictionLog.log(context, packageName, "restrict-hard",
                "battery-whitelist-removed", "removed from deviceidle whitelist");
        return true;
    }

    private boolean restoreBatteryWhitelist(String packageName) {
        Set<String> removed = getBatteryWhitelistRemoved();
        if (!removed.contains(packageName)) return true;
        ShellManager.ShellResult result = privilegedShell.updateDeviceIdleWhitelist(
                packageName, PrivilegedShell.DeviceIdleWhitelistAction.ADD);
        if (!result.succeeded()) return false;
        // Do not discard the durable ownership marker on a failed ADD.
        removed.remove(packageName);
        saveBatteryWhitelistRemoved(removed);
        BackgroundRestrictionLog.log(context, packageName, "allow",
                "battery-whitelist-restored", "restored to deviceidle whitelist");
        return true;
    }


    public void ensureBatteryWhitelistRestriction(String packageName) {
        applyBatteryWhitelistRemoval(packageName);
    }


    private Set<String> getActualBackgroundRestrictedApps() {
        return getBackgroundRestrictionState().restrictedPackages;
    }

    private BackgroundRestrictionState getBackgroundRestrictionState() {
        Set<String> fallbackPackages = getBackgroundRestrictedApps();

        if (!supportsBackgroundRestriction() || !shellManager.hasAnyShellPermission()) {
            return new BackgroundRestrictionState(fallbackPackages, false);
        }

        StringBuilder batchedCommand = new StringBuilder();
        String mode = "ignore";
        int queryIndex = 0;
        for (int i = 0; i < ALL_OPS.length; i++) {
            if (!isOpSupported(i)) continue;
            String op = ALL_OPS[i];
            {
                String marker = "---APPOPS-" + queryIndex + "---";
                batchedCommand.append("echo ").append(marker).append("; ")
                        .append("cmd appops query-op --user current ").append(op).append(" ").append(mode)
                        .append("; ");
                queryIndex++;
            }
        }

        if (queryIndex == 0) {
            return new BackgroundRestrictionState(fallbackPackages, false);
        }

        String combinedOutput = shellManager.runShellCommandAndGetFullOutput(batchedCommand.toString());

        Set<String> restrictedPackages = new HashSet<>();
        boolean querySucceeded = false;

        if (combinedOutput != null) {
            querySucceeded = true;
            String[] sections = combinedOutput.split("---APPOPS-\\d+---");
            for (int s = 1; s < sections.length; s++) {
                String section = sections[s].trim();
                if (!section.isEmpty()) {
                    mergeBackgroundRestrictedPackages(restrictedPackages, section);
                }
            }

        }

        return new BackgroundRestrictionState(querySucceeded ? restrictedPackages : fallbackPackages, querySucceeded);
    }


    private void mergeBackgroundRestrictedPackages(Set<String> packages, String output) {
        if (output == null || output.trim().isEmpty()) {
            return;
        }
        Matcher matcher = PACKAGE_NAME_PATTERN.matcher(output);
        while (matcher.find()) {
            packages.add(matcher.group());
        }
    }

    private void applyBackgroundRestrictionState(AppModel model, Set<String> desiredPackages,
            BackgroundRestrictionState actualState) {
        boolean desired = desiredPackages.contains(model.getPackageName());
        model.setBackgroundRestrictionDesired(desired);
        model.setBackgroundRestrictionActualKnown(actualState.querySucceeded);
        if (actualState.querySucceeded) {
            model.setBackgroundRestrictionActual(actualState.restrictedPackages.contains(model.getPackageName()));
        } else {
            model.setBackgroundRestrictionActual(desired);
        }
    }

    Set<String> sanitizeBackgroundRestrictionTargets(Set<String> targetPackages) {
        Set<String> desiredPackages = new HashSet<>();
        if (targetPackages == null) {
            return desiredPackages;
        }
        for (String packageName : targetPackages) {
            if (PackageNameValidator.isValid(packageName) && !packageName.equals(context.getPackageName())) {
                desiredPackages.add(packageName);
            }
        }
        return desiredPackages;
    }


    public void checkAndRepairRestrictions(Set<String> desired, RestrictionsScheduler scheduler) {
        shellExecutor.execute(() -> {
            Set<String> hardSet   = getHardRestrictedApps();
            Set<String> manualSet = getManualRestrictedApps();

            Map<String, List<String>> drifted = collectDriftedOps(desired, hardSet, manualSet);

            if (drifted.isEmpty()) {

                return;
            }

            int repairedCount = 0;
            for (Map.Entry<String, List<String>> entry : drifted.entrySet()) {
                String pkg           = entry.getKey();
                List<String> missing = entry.getValue();

                // The user may have removed the app while this repair was queued.
                if (!getBackgroundRestrictedApps().contains(pkg)) continue;

                if (scheduler != null
                        && scheduler.isProtected(pkg, RestrictionsScheduler.PROTECT_BG_RESTRICTIONS)) {

                    BackgroundRestrictionLog.log(context, pkg, "watchdog",
                            "skipped", "scheduler-protected");
                    continue;
                }


                int ok = 0, fail = 0;
                List<String> failedOps = new ArrayList<>();
                List<String> repairedOps = new ArrayList<>();
                for (String op : missing) {
                    boolean succeeded = privilegedShell.setAppOp(
                            pkg, op, PrivilegedShell.AppOpMode.IGNORE).succeeded();
                    if (succeeded) { ok++; repairedOps.add(op); } else { fail++; failedOps.add(op); }
                }

                if (hardSet.contains(pkg)) {
                    applyBatteryWhitelistRemoval(pkg);
                }

                String outcome = fail == 0 ? "ok" : (ok > 0 ? "partial" : "failed");
                String detail = "missing=" + missing.size() + " repaired=" + ok + "/" + (ok + fail);
                if (!repairedOps.isEmpty()) {
                    detail += " repairedOps=" + repairedOps.toString().replace(", ", ",");
                }
                if (!failedOps.isEmpty()) {
                    detail += " failedOps=" + failedOps.toString().replace(", ", ",");
                }
                BackgroundRestrictionLog.log(context, pkg, "watchdog", outcome, detail);
                if (ok > 0) repairedCount++;
            }

            final int total    = drifted.size();
            final int repaired = repairedCount;

        });
    }


    private Map<String, List<String>> collectDriftedOps(Set<String> desired,
            Set<String> hardSet, Set<String> manualSet) {


        Map<String, Set<String>> actualRestrictedByOp = new HashMap<>();
        for (int i = 0; i < ALL_OPS.length; i++) {
            if (!isOpSupported(i)) continue;
            String op = ALL_OPS[i];
            Set<String> restricted = new HashSet<>();
            String ignoreOut = shellManager.runShellCommandAndGetFullOutput(
                    "cmd appops query-op --user current " + op + " ignore");
            if (ignoreOut != null) {
                mergeBackgroundRestrictedPackages(restricted, ignoreOut);
            } else {

            }
            actualRestrictedByOp.put(op, restricted);
        }

        Map<String, List<String>> drifted = new LinkedHashMap<>();
        for (String pkg : desired) {
            List<String> required = getRequiredOpsForPackage(pkg, hardSet, manualSet);
            List<String> missing  = new ArrayList<>();
            for (String op : required) {
                if (!actualRestrictedByOp.getOrDefault(op, Collections.emptySet()).contains(pkg)) {
                    missing.add(op);
                }
            }
            if (!missing.isEmpty()) drifted.put(pkg, missing);
        }
        return drifted;
    }


    private List<String> getRequiredOpsForPackage(String pkg,
            Set<String> hardSet, Set<String> manualSet) {
        if (hardSet.contains(pkg) || manualSet.contains(pkg)) {
            int appliedMask = getAppliedOpsMask(pkg);
            if (appliedMask != 0) {

                List<String> ops = new ArrayList<>();
                for (int i = 0; i < ALL_OPS.length; i++) {
                    if ((appliedMask & (1 << i)) != 0) ops.add(ALL_OPS[i]);
                }
                return ops;
            }

            if (hardSet.contains(pkg)) {
                List<String> ops = new ArrayList<>();
                for (int i = 0; i < ALL_OPS.length; i++) {
                    if (isOpSupported(i)) ops.add(ALL_OPS[i]);
                }
                return ops;
            }
            int mask = filterSupportedMask(getManualOpsMask(pkg));
            List<String> ops = new ArrayList<>();
            for (int i = 0; i < ALL_OPS.length; i++) {
                if ((mask & (1 << i)) != 0) ops.add(ALL_OPS[i]);
            }
            return ops;
        }

        if (getMediumRestrictedApps().contains(pkg)) {
            int appliedMask = getAppliedOpsMask(pkg);
            if (appliedMask != 0) {
                List<String> ops = new ArrayList<>();
                for (int i = 0; i < ALL_OPS.length; i++) {
                    if ((appliedMask & (1 << i)) != 0) ops.add(ALL_OPS[i]);
                }
                return ops;
            }
            return Arrays.asList(MEDIUM_OPS).stream()
                    .filter(BackgroundAppManager::isOpSupported)
                    .collect(java.util.stream.Collectors.toList());
        }

        return Collections.singletonList(BACKGROUND_RESTRICTION_OP);
    }


    private void logRestrictionResult(String packageName, String action,
            ShellManager.ShellResult appOpsResult, ShellManager.ShellResult forceStopResult) {
        logRestrictionResult(packageName, action, appOpsResult, forceStopResult, null, 0);
    }

    private void logRestrictionResult(String packageName, String action,
            ShellManager.ShellResult appOpsResult, ShellManager.ShellResult forceStopResult,
            int[] opsCount) {
        logRestrictionResult(packageName, action, appOpsResult, forceStopResult, opsCount, 0);
    }

    private void logRestrictionResult(String packageName, String action,
            ShellManager.ShellResult appOpsResult, ShellManager.ShellResult forceStopResult,
            int[] opsCount, int bucket) {
        StringBuilder detail = new StringBuilder();
        if (opsCount != null) {
            int ok    = opsCount[0];
            int fail  = opsCount[1];
            int total = ok + fail;
            if (fail == 0) {
                detail.append("appops=ok(").append(ok).append("/").append(total).append(")");
            } else if (ok == 0) {
                detail.append("appops=failed(0/").append(total).append(")");
            } else {
                detail.append("appops=partial(").append(ok).append("/").append(total).append(")");
            }
            if (fail > 0 && opsCount.length > 2) {
                detail.append(" failedOps=").append(opsMaskToNames(opsCount[2]));
            }
            if (opsCount.length > 4 && opsCount[4] != 0) {
                detail.append(" skippedOps=").append(opsMaskToNames(opsCount[4]));
            }
        } else {
            detail.append("appops=").append(formatShellOutcome(appOpsResult));
        }
        if (bucket != 0) {
            detail.append(" bucket=").append(bucket);
        }
        if (forceStopResult != null) {
            detail.append(" force-stop=").append(formatShellOutcome(forceStopResult));
        }
        boolean appOpsOk = opsCount != null
                ? opsCount[1] == 0
                : appOpsResult != null && appOpsResult.succeeded();
        String outcome = appOpsOk && (forceStopResult == null || forceStopResult.succeeded())
                ? "ok"
                : (opsCount != null && opsCount[0] > 0 ? "partial" : "failed");
        BackgroundRestrictionLog.log(context, packageName, action, outcome, detail.toString());
    }

    private void logRestrictionVerification(String packageName, String action, BackgroundRestrictionState state,
            boolean desiredRestricted) {
        if (!state.querySucceeded) {
            BackgroundRestrictionLog.log(context, packageName, action, "verify-unavailable", "AppOps query failed");
            return;
        }
        boolean isRestricted = state.restrictedPackages.contains(packageName);
        BackgroundRestrictionLog.log(context, packageName, action,
                desiredRestricted == isRestricted ? "verified" : "verify-failed",
                "expected=" + (desiredRestricted ? "restricted" : "allowed")
                        + " actual=" + (isRestricted ? "restricted" : "allowed"));
    }

    static String opsMaskToNames(int mask) {
        StringBuilder sb = new StringBuilder("[");
        boolean first = true;
        for (int i = 0; i < ALL_OPS.length; i++) {
            if ((mask & (1 << i)) != 0) {
                if (!first) sb.append(",");
                sb.append(ALL_OPS[i]);
                first = false;
            }
        }
        sb.append("]");
        return sb.toString();
    }

    private String formatShellOutcome(ShellManager.ShellResult result) {
        if (result == null) {
            return "n/a";
        }
        StringBuilder detail = new StringBuilder(result.succeeded() ? "ok" : "failed");
        if (!result.output().isEmpty()) {
            detail.append("[").append(result.output()).append("]");
        } else if (!result.succeeded() && result.exitCode() >= 0) {
            detail.append("[exit=").append(result.exitCode()).append("]");
        }
        return detail.toString();
    }

    public String getBackgroundRestrictionLogText() {
        return BackgroundRestrictionLog.readDisplayText(context);
    }

    public void clearBackgroundRestrictionLog() {
        BackgroundRestrictionLog.clear(context);
    }


    private static final class BackgroundRestrictionState {
        private final Set<String> restrictedPackages;
        private final boolean querySucceeded;

        private BackgroundRestrictionState(Set<String> restrictedPackages, boolean querySucceeded) {
            this.restrictedPackages = restrictedPackages;
            this.querySucceeded = querySucceeded;
        }
    }


    public Set<String> getHiddenApps() {
        return new HashSet<>(sharedpreferences.getStringSet(KEY_HIDDEN_APPS, new HashSet<>()));
    }

    public void saveHiddenApps(Set<String> hiddenApps) {
        sharedpreferences.edit().putStringSet(KEY_HIDDEN_APPS, new HashSet<>(hiddenApps)).apply();
    }

    public Set<String> getWhitelistedApps() {
        return new HashSet<>(sharedpreferences.getStringSet(KEY_WHITELISTED_APPS, new HashSet<>()));
    }

    public Set<String> getBackgroundRestrictedApps() {
        return new HashSet<>(sharedpreferences.getStringSet(KEY_AUTOSTART_DISABLED_APPS, new HashSet<>()));
    }

    public void saveBackgroundRestrictedApps(Set<String> packageNames) {
        sharedpreferences.edit().putStringSet(KEY_AUTOSTART_DISABLED_APPS, new HashSet<>(packageNames)).apply();
    }


    private boolean isInstalled(String packageName) {
        try {
            context.getPackageManager().getApplicationInfo(packageName, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private Map<String, String> getAppliedRestrictionSignatures() {
        Map<String, String> signatures = new HashMap<>();
        for (Map.Entry<String, ?> entry : sharedpreferences.getAll().entrySet()) {
            if (entry.getKey().startsWith(KEY_APPLIED_RESTRICTION_PREFIX)
                    && entry.getValue() instanceof String) {
                signatures.put(entry.getKey().substring(KEY_APPLIED_RESTRICTION_PREFIX.length()),
                        (String) entry.getValue());
            }
        }
        return signatures;
    }

    /** @param signature null forgets the app */
    private void saveAppliedRestrictionSignature(String packageName, String signature) {
        SharedPreferences.Editor editor = sharedpreferences.edit();
        if (signature == null) {
            editor.remove(KEY_APPLIED_RESTRICTION_PREFIX + packageName);
        } else {
            editor.putString(KEY_APPLIED_RESTRICTION_PREFIX + packageName, signature);
        }
        editor.apply();
    }

    public int getAppliedOpsMask(String packageName) {
        return sharedpreferences.getInt(KEY_APPLIED_OPS_MASK_PREFIX + packageName, 0);
    }

    private void saveAppliedOpsMask(String packageName, int mask) {
        sharedpreferences.edit()
                .putInt(KEY_APPLIED_OPS_MASK_PREFIX + packageName, mask)
                .apply();

    }

    private void clearAppliedOpsMask(String packageName) {
        sharedpreferences.edit()
                .remove(KEY_APPLIED_OPS_MASK_PREFIX + packageName)
                .apply();
    }

    public Set<String> getHardRestrictedApps() {
        return new HashSet<>(sharedpreferences.getStringSet(KEY_HARD_RESTRICTION_APPS, new HashSet<>()));
    }

    public void saveHardRestrictedApps(Set<String> packageNames) {
        sharedpreferences.edit().putStringSet(KEY_HARD_RESTRICTION_APPS, new HashSet<>(packageNames)).apply();
    }

    public boolean isHardRestricted(String packageName) {
        return getHardRestrictedApps().contains(packageName);
    }

    public Set<String> getMediumRestrictedApps() {
        return new HashSet<>(sharedpreferences.getStringSet(KEY_MEDIUM_RESTRICTION_APPS, new HashSet<>()));
    }

    public void saveMediumRestrictedApps(Set<String> packageNames) {
        sharedpreferences.edit().putStringSet(KEY_MEDIUM_RESTRICTION_APPS, new HashSet<>(packageNames)).apply();
    }

    public boolean isMediumRestricted(String packageName) {
        return getMediumRestrictedApps().contains(packageName);
    }


    public Set<String> getManualRestrictedApps() {
        return new HashSet<>(sharedpreferences.getStringSet(KEY_MANUAL_RESTRICTION_APPS, new HashSet<>()));
    }

    public void saveManualRestrictedApps(Set<String> packageNames) {
        sharedpreferences.edit().putStringSet(KEY_MANUAL_RESTRICTION_APPS, new HashSet<>(packageNames)).apply();
    }


    public int getManualOpsMask(String packageName) {
        int storedMask = sharedpreferences.getInt(KEY_MANUAL_OPS_PREFIX + packageName, 0x01);
        return ManualOpsMaskPolicy.sanitize(storedMask, ALL_OPS.length);
    }

    public void saveManualOpsMask(String packageName, int mask) {
        int boundedMask = ManualOpsMaskPolicy.sanitize(mask, ALL_OPS.length);
        sharedpreferences.edit().putInt(KEY_MANUAL_OPS_PREFIX + packageName, boundedMask).apply();

    }

    public int getManualBucket(String packageName) {
        return sharedpreferences.getInt(KEY_MANUAL_BUCKET_PREFIX + packageName, 0);
    }

    public void saveManualBucket(String packageName, int bucket) {
        sharedpreferences.edit().putInt(KEY_MANUAL_BUCKET_PREFIX + packageName, bucket).apply();
    }

    public boolean getManualWhitelistRemoval(String packageName) {
        return sharedpreferences.getBoolean(KEY_MANUAL_WHITELIST_REMOVAL_PREFIX + packageName, false);
    }

    public void saveManualWhitelistRemoval(String packageName, boolean value) {
        sharedpreferences.edit().putBoolean(KEY_MANUAL_WHITELIST_REMOVAL_PREFIX + packageName, value).apply();
    }


    public String describeOpsMask(int mask) {
        if (mask == 0) return "[none]";
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < ALL_OPS.length; i++) {
            if ((mask & (1 << i)) != 0) {
                if (sb.length() > 1) sb.append(", ");
                sb.append(ALL_OPS[i]);
            }
        }
        sb.append("]");
        return sb.toString();
    }

    public Set<String> getBatteryWhitelistRemoved() {
        return new HashSet<>(sharedpreferences.getStringSet(KEY_BATTERY_WHITELIST_REMOVED, new HashSet<>()));
    }

    public void saveBatteryWhitelistRemoved(Set<String> packages) {
        sharedpreferences.edit().putStringSet(KEY_BATTERY_WHITELIST_REMOVED, new HashSet<>(packages)).apply();
    }


    public String formatMemorySize(long kb) {
        if (kb < 1024)
            return kb + " KB";
        else if (kb < 1024 * 1024)
            return String.format(java.util.Locale.US, "%.2f MB", kb / 1024f);
        else
            return String.format(java.util.Locale.US, "%.2f GB", kb / (1024f * 1024f));
    }

    public List<AppModel> getCurrentAppsList() {
        return currentAppsList;
    }
}
