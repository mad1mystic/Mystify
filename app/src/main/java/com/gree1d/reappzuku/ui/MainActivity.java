package com.gree1d.reappzuku.ui;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.Manifest;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.text.SpannableString;
import android.text.Spannable;
import android.text.style.ForegroundColorSpan;

import androidx.appcompat.app.AppCompatActivity;
import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.widget.SearchView;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.gree1d.reappzuku.databinding.ActivityMainBinding;
import com.gree1d.reappzuku.core.KaruiAnim;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

import android.widget.PopupMenu;
import android.widget.Toast;
import android.net.Uri;
import androidx.appcompat.app.AlertDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.snackbar.Snackbar;

import android.widget.PopupWindow;
import android.widget.ImageView;
import android.view.LayoutInflater;
import android.widget.CheckBox;

import rikka.shizuku.Shizuku;

import com.gree1d.reappzuku.utils.AppModel;
import com.gree1d.reappzuku.utils.FocusHighlightUtil;

import java.util.Locale;
import static com.gree1d.reappzuku.core.PreferenceKeys.*;
import static com.gree1d.reappzuku.core.AppConstants.*;

import com.gree1d.reappzuku.core.FirstRunPolicy;
import com.gree1d.reappzuku.core.RecommendationEffect;
import com.gree1d.reappzuku.core.SuggestionLoader;
import com.gree1d.reappzuku.core.AppPolicyQuickChoice;
import com.gree1d.reappzuku.core.ShellManager;
import com.gree1d.reappzuku.core.ShellBackendState;
import com.gree1d.reappzuku.core.BackgroundWorkPolicy;
import com.gree1d.reappzuku.core.AppPolicyListSnapshot;
import com.gree1d.reappzuku.core.AppPolicyListState;
import com.gree1d.reappzuku.core.AppListBulkSelectionPolicy;
import com.gree1d.reappzuku.core.AppListEmptyStatePolicy;
import com.gree1d.reappzuku.core.App;
import com.gree1d.reappzuku.manager.BackgroundAppManager;
import com.gree1d.reappzuku.manager.AutoKillManager;
import com.gree1d.reappzuku.manager.RamMonitor;
import com.gree1d.reappzuku.manager.CpuMonitor;
import com.gree1d.reappzuku.utils.triggers.AppTriggersAnalyzer;
import com.gree1d.reappzuku.core.BaseActivity;
import com.gree1d.reappzuku.R;
import com.gree1d.reappzuku.core.AppConstants;
import com.gree1d.reappzuku.manager.ScanSystem;
import com.gree1d.reappzuku.service.ShappkyService;



public class MainActivity extends BaseActivity {
    private static final int NOTIFICATION_PERMISSION_CODE = 1;

    private ActivityMainBinding binding;
    private int currentNavBarHeight = 0;
    private Handler handler;
    private ExecutorService executor;
    private ExecutorService shellExecutor;
    private ShellManager shellManager;
    private BackgroundAppManager appManager;
    private AutoKillManager autoKillManager;
    private RamMonitor ramMonitor;
    private CpuMonitor cpuMonitor;
    private BackgroundAppsRecyclerViewAdapter listAdapter;
    private final List<AppModel> appsDataList = new ArrayList<>();
    private final List<AppModel> fullAppsList = new ArrayList<>();
    private String currentSearchQuery = "";
    private boolean hasCompletedAppLoad = false;
    private int currentSortMode = AppConstants.SORT_MODE_DEFAULT;
    private int currentPolicyFilterMask = AppPolicyListState.FILTER_NONE;
    private MenuItem selectAllMenuItem;
    private volatile boolean loadInFlight = false;
    /** A returning user sees the list at once; it is rescanned only when it is this old. */
    private static final long LIST_STALE_MS = 5 * 60 * 1000L;
    private static final long KILL_RECONCILE_DELAY_MS = 2000L;
    private long lastLoadFinishedAt = 0L;
    private int loadedSettingsKey = 0;
    private final Runnable quietReconcile = () -> loadBackgroundAppsInternal(true);
    private volatile boolean reloadRequested = false;
    private volatile boolean shellPreparationInFlight = false;
    private Snackbar shellAccessSnackbar;

    private int appliedAccent;
    private boolean appliedIsAmoled;
    private int appliedCustomColor;
    private int appliedOnColor;

    private final Shizuku.OnRequestPermissionResultListener shizukuPermissionListener = (requestCode, grantResult) -> {

        if (grantResult == PackageManager.PERMISSION_GRANTED) {
            // Permission is not readiness. Wait for the UserService connection
            // before any shell-backed app scan starts.
            prepareShellAndLoadApps();
        } else {
            // Keep the list untouched when permission is denied. In particular,
            // do not leave pull-to-refresh spinning after a manual retry.
            if (binding != null) {
                binding.swiperefreshlayout1.setRefreshing(false);
            }
            showShellAccessUnavailable();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setupBackButtonBehavior();


        App app = (App) getApplication();
        handler = new Handler(Looper.getMainLooper());
        executor = app.getSharedExecutor();
        shellExecutor = app.getShellExecutor();
        shellManager = app.getShellManager();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this,
                    Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this,
                        new String[] { Manifest.permission.POST_NOTIFICATIONS },
                        NOTIFICATION_PERMISSION_CODE);
            }
        }

        binding = ActivityMainBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        setSupportActionBar(binding.toolbar);
        int accent = sharedPreferences.getInt(KEY_ACCENT, ACCENT_SYSTEM);
        boolean isAmoled = sharedPreferences.getBoolean(KEY_AMOLED, false);
        if (accent == ACCENT_CUSTOM) {
            int customColor = sharedPreferences.getInt(KEY_ACCENT_CUSTOM_COLOR, ACCENT_CUSTOM_DEFAULT_COLOR);
            int onColor = sharedPreferences.getInt(KEY_ACCENT_ON_COLOR, ACCENT_ON_WHITE) == ACCENT_ON_BLACK
                    ? Color.BLACK : Color.WHITE;
            binding.toolbar.setBackgroundColor(customColor);
            binding.toolbar.setTitleTextColor(onColor);
            if (binding.toolbar.getNavigationIcon() != null)
                androidx.core.graphics.drawable.DrawableCompat.setTint(
                        binding.toolbar.getNavigationIcon(), onColor);
        } else if (accent == ACCENT_SYSTEM) {
            binding.toolbar.setBackgroundColor(ContextCompat.getColor(this, R.color.toolbar_navy));
            binding.toolbar.setTitleTextColor(Color.WHITE);
        } else {
            binding.toolbar.setTitleTextColor(isLightAccent() ? Color.BLACK : Color.WHITE);
        }
        appliedAccent = accent;
        appliedIsAmoled = isAmoled;
        appliedCustomColor = sharedPreferences.getInt(KEY_ACCENT_CUSTOM_COLOR, ACCENT_CUSTOM_DEFAULT_COLOR);
        appliedOnColor = sharedPreferences.getInt(KEY_ACCENT_ON_COLOR, ACCENT_ON_WHITE);

        appManager = new BackgroundAppManager(this, handler, executor, shellExecutor, shellManager);
        autoKillManager = new AutoKillManager(this, handler, executor, shellManager, appManager.getCurrentAppsList());
        ramMonitor = new RamMonitor(this, handler, binding.ramUsage, binding.ramUsageText);
        cpuMonitor = new CpuMonitor(handler, executor, shellManager);
        cpuMonitor.setOnCpuUpdateListener(() -> {
            if (currentSortMode == AppConstants.SORT_MODE_CPU_DESC
                    || currentSortMode == AppConstants.SORT_MODE_CPU_ASC) {
                appManager.sortAppList(appsDataList, currentSortMode);
            }

            listAdapter.updateCpu(appsDataList);
        });

        listAdapter = new BackgroundAppsRecyclerViewAdapter(this);
        binding.recyclerView.setLayoutManager(new androidx.recyclerview.widget.LinearLayoutManager(this));
        binding.recyclerView.setAdapter(listAdapter);

        cpuMonitor.setAppsList(fullAppsList);

        setupKillButton();
        setupBottomNavigation();
        setupSections();
        setupListeners();

        loadSettingsAndApplyToManager();

        prepareShellAndLoadApps();

        ramMonitor.startMonitoring();

    }

    private void setupBackButtonBehavior() {
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (sharedPreferences.getBoolean(KEY_EXIT_ON_BACK, false)
                        && BackgroundWorkPolicy.isOnDemandBehaviorAllowed(MainActivity.this)) {
                    // This is deliberately stronger than Android's normal Back action:
                    // release the Shizuku user service, remove the task, then terminate
                    // only ReAppzuku's main process. The isolated :shizuku provider
                    // process remains available for the next on-demand launch.
                    shellManager.unbindUserService();
                    finishAndRemoveTask();
                    android.os.Process.killProcess(android.os.Process.myPid());
                    return;
                }

                // Preserve Android's normal Back behavior when the option is disabled.
                setEnabled(false);
                getOnBackPressedDispatcher().onBackPressed();
                setEnabled(true);
            }
        });
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();

        dismissShellAccessStatus();
        ramMonitor.stopMonitoring();
        handler.removeCallbacksAndMessages(null);
        loadInFlight = false;
        binding = null;
    }

    @Override
    protected void onStart() {
        super.onStart();

        shellManager.setShizukuPermissionListener(shizukuPermissionListener);
        // The Binder can arrive after the first backend probe has already observed
        // SHIZUKU_UNAVAILABLE. Re-enter preparation when it becomes available so a
        // first-run permission request cannot be lost in that race. The listener is
        // sticky, which also covers a Binder that arrived just before onStart().
        shellManager.setShizukuBinderListeners(this, this::prepareShellAndLoadApps, null);
    }

    @Override
    protected void onStop() {
        super.onStop();

        shellManager.removeShizukuPermissionListener(shizukuPermissionListener);
        shellManager.removeShizukuBinderListeners(this);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
    }

    private void updateRecyclerBottomPadding() {
        int bottomNavHeight = binding.bottomNavigation.getRoot().getHeight();
        if (bottomNavHeight == 0) return;
        int topPadding = binding.recyclerView.getPaddingTop();
        binding.recyclerView.setPadding(0, topPadding, 0, bottomNavHeight);
    }

    private void setKillButtonBottomMargin(int marginPx) {
        android.view.ViewGroup.LayoutParams lp = binding.killButton.getLayoutParams();
        if (lp instanceof androidx.coordinatorlayout.widget.CoordinatorLayout.LayoutParams) {
            ((androidx.coordinatorlayout.widget.CoordinatorLayout.LayoutParams) lp).bottomMargin = marginPx;
            binding.killButton.setLayoutParams(lp);
        }

        android.view.ViewGroup.LayoutParams scrimLp = binding.killButtonNavScrim.getLayoutParams();
        if (marginPx > 0) {
            scrimLp.height = marginPx;
            binding.killButtonNavScrim.setLayoutParams(scrimLp);
            binding.killButtonNavScrim.setVisibility(View.VISIBLE);
        } else {
            binding.killButtonNavScrim.setVisibility(View.GONE);
        }
    }

    private void setupBottomNavigation() {
        binding.bottomNavigation.navBtnMain.setSelected(true); binding.bottomNavigation.navTextMain.setSelected(true);
        binding.bottomNavigation.navBtnSettings.setSelected(false); binding.bottomNavigation.navTextSettings.setSelected(false);
        binding.bottomNavigation.navBtnStatistics.setSelected(false); binding.bottomNavigation.navTextStatistics.setSelected(false);
        binding.bottomNavigation.navBtnMain.setOnClickListener(v -> {});
        binding.bottomNavigation.navBtnSettings.setOnClickListener(v -> {
            startActivity(new Intent(this, SettingsActivity.class));
            finish();
        });
        binding.bottomNavigation.navBtnStatistics.setOnClickListener(v -> {
            startActivity(new Intent(this, StatisticsActivity.class));
            finish();
        });

        // Karui text tabs provide their own square indicator/ripple; do not
        // let the generic focus highlight replace that background.

        applyNavBarInsets(binding.bottomNavigation.getRoot());
    }

    // ---- Mystify super-app sections (Karui accordion) ----

    private android.animation.ValueAnimator sectionKaruiAnimator;
    private android.animation.ValueAnimator sectionPlainerAnimator;

    private void setupSections() {
        String open = sharedPreferences.getString(KEY_MYSTIFY_OPEN_SECTION, "karui");
        applySectionState(binding.sectionKaruiContent, binding.sectionKaruiArrow,
                "karui".equals(open), false);
        applySectionState(binding.sectionPlainerContent, binding.sectionPlainerArrow,
                "plainer".equals(open), false);

        binding.sectionKaruiHeader.setOnClickListener(v -> onSectionHeaderClicked(true));
        binding.sectionPlainerHeader.setOnClickListener(v -> onSectionHeaderClicked(false));

        View.OnClickListener tileListener = v -> {
            CharSequence label = ((TextView) v).getText();
            Toast.makeText(this,
                    getString(R.string.karui_module_coming_soon, label),
                    Toast.LENGTH_SHORT).show();
        };
        binding.karuiTileNotes.setOnClickListener(tileListener);
        binding.karuiTileTasks.setOnClickListener(tileListener);
        binding.karuiTileCalendar.setOnClickListener(tileListener);
        binding.karuiTilePomodoro.setOnClickListener(tileListener);
        binding.karuiTileQr.setOnClickListener(tileListener);
        binding.karuiTileClock.setOnClickListener(tileListener);

        binding.plainerOpenButton.setOnClickListener(v ->
                Toast.makeText(this, R.string.plainer_coming_soon, Toast.LENGTH_SHORT).show());
    }

    private void onSectionHeaderClicked(boolean karuiHeader) {
        String current = sharedPreferences.getString(KEY_MYSTIFY_OPEN_SECTION, "karui");
        String tapped = karuiHeader ? "karui" : "plainer";
        String other = karuiHeader ? "plainer" : "karui";
        boolean tappedOpen = tapped.equals(current);

        sharedPreferences.edit()
                .putString(KEY_MYSTIFY_OPEN_SECTION, tappedOpen ? "none" : tapped)
                .apply();

        View tappedContent = karuiHeader ? binding.sectionKaruiContent : binding.sectionPlainerContent;
        View tappedArrow = karuiHeader ? binding.sectionKaruiArrow : binding.sectionPlainerArrow;
        View otherContent = karuiHeader ? binding.sectionPlainerContent : binding.sectionKaruiContent;
        View otherArrow = karuiHeader ? binding.sectionPlainerArrow : binding.sectionKaruiArrow;

        if (otherContent.getVisibility() == View.VISIBLE) {
            applySectionState(otherContent, otherArrow, false, true);
        }
        applySectionState(tappedContent, tappedArrow, !tappedOpen, true);
    }

    private void applySectionState(View content, View arrow, boolean expand, boolean animate) {
        if (expand) {
            arrow.setContentDescription(getString(R.string.section_collapse));
            animateArrow(arrow, 180f);
            if (!animate) {
                content.setVisibility(View.VISIBLE);
                content.getLayoutParams().height =
                        android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
                content.requestLayout();
                return;
            }
            cancelSectionAnimator(content);
            content.setVisibility(View.VISIBLE);
            int target = KaruiAnim.measuredHeight(content);
            content.getLayoutParams().height = 0;
            android.animation.ValueAnimator animator = KaruiAnim.animateHeight(content, 0, target, () -> {
                content.getLayoutParams().height =
                        android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
                content.requestLayout();
            });
            trackSectionAnimator(content, animator);
        } else {
            arrow.setContentDescription(getString(R.string.section_expand));
            animateArrow(arrow, 0f);
            if (!animate) {
                content.setVisibility(View.GONE);
                content.getLayoutParams().height =
                        android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
                content.requestLayout();
                return;
            }
            cancelSectionAnimator(content);
            int from = content.getHeight() > 0
                    ? content.getHeight() : KaruiAnim.measuredHeight(content);
            android.animation.ValueAnimator animator = KaruiAnim.animateHeight(content, from, 0, () -> {
                content.setVisibility(View.GONE);
                content.getLayoutParams().height =
                        android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
                content.requestLayout();
            });
            trackSectionAnimator(content, animator);
        }
    }

    private void cancelSectionAnimator(View content) {
        android.animation.ValueAnimator animator = content == binding.sectionKaruiContent
                ? sectionKaruiAnimator : sectionPlainerAnimator;
        if (animator != null && animator.isRunning()) {
            animator.cancel();
        }
    }

    private void trackSectionAnimator(View content, android.animation.ValueAnimator animator) {
        if (content == binding.sectionKaruiContent) {
            sectionKaruiAnimator = animator;
        } else {
            sectionPlainerAnimator = animator;
        }
    }

    private void animateArrow(View arrow, float targetRotation) {
        arrow.animate()
                .rotation(targetRotation)
                .setDuration(240)
                .setInterpolator(KaruiAnim.EASE_OUT)
                .start();
    }

    private boolean isLightAccent() {
        int accent = sharedPreferences.getInt(KEY_ACCENT, ACCENT_SYSTEM);
        if (accent == ACCENT_CUSTOM) {
            return sharedPreferences.getInt(KEY_ACCENT_ON_COLOR, ACCENT_ON_WHITE) == ACCENT_ON_BLACK;
        }
        return accent == ACCENT_APRICOT || accent == ACCENT_SKY ||
                accent == ACCENT_PAPAYA || accent == ACCENT_LAVENDER ||
                accent == ACCENT_MINT || accent == ACCENT_PEACH ||
                accent == ACCENT_POWDER || accent == ACCENT_FOG;
    }

    private void setupKillButton() {
        int accent = sharedPreferences.getInt(KEY_ACCENT, ACCENT_SYSTEM);
        int killButtonColor;
        if (accent == ACCENT_CUSTOM) {
            int customColor = sharedPreferences.getInt(KEY_ACCENT_CUSTOM_COLOR, ACCENT_CUSTOM_DEFAULT_COLOR);
            int onColor = sharedPreferences.getInt(KEY_ACCENT_ON_COLOR, ACCENT_ON_WHITE) == ACCENT_ON_BLACK
                    ? Color.BLACK : Color.WHITE;
            binding.killButton.setBackgroundTintList(
                    ColorStateList.valueOf(customColor));
            binding.killButton.setTextColor(onColor);
            killButtonColor = customColor;
        } else if (accent != ACCENT_SYSTEM) {
            int accentColor = resolveColorAttr(androidx.appcompat.R.attr.colorPrimary);
            binding.killButton.setBackgroundTintList(
                    ColorStateList.valueOf(accentColor));
            binding.killButton.setTextColor(isLightAccent() ? Color.BLACK : Color.WHITE);
            killButtonColor = accentColor;
        } else {
            killButtonColor = Color.parseColor("#0136FF");
            binding.killButton.setBackgroundTintList(
                    ColorStateList.valueOf(killButtonColor));
            binding.killButton.setTextColor(Color.WHITE);
        }
        binding.killButtonNavScrim.setBackgroundColor(killButtonColor);
    }

    private void setupListeners() {
        binding.swiperefreshlayout1.setOnRefreshListener(() -> {

            loadBackgroundApps();
        });
        binding.killButton.setOnClickListener(view -> killSelectedApps());
        binding.scanButtonLayout.setOnClickListener(v -> showSystemScanDialog());

        ViewCompat.setOnApplyWindowInsetsListener(binding.recyclerView, (v, insets) -> {
            updateRecyclerBottomPadding();
            return insets;
        });
        binding.bottomNavigation.getRoot().addOnLayoutChangeListener(
                (v, l, t, r, b, ol, ot, or, ob) -> updateRecyclerBottomPadding());

        ViewCompat.setOnApplyWindowInsetsListener(binding.coordinator, (v, insets) -> {
            currentNavBarHeight = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom;
            if (binding.killButton.getVisibility() == View.VISIBLE) {
                setKillButtonBottomMargin(currentNavBarHeight);
            }
            return insets;
        });

        listAdapter.setOnAppActionListener(new BackgroundAppsRecyclerViewAdapter.OnAppActionListener() {
            @Override
            public void onKillApp(AppModel app, int position) {
                final String killedPackage = app.getPackageName();
                autoKillManager.killApp(killedPackage, () -> onAppKilled(killedPackage));
            }

            @Override
            public void onAppClick(AppModel app, int position) {
                if (app.isProtected() || app.isWhitelisted()) {
                    return;
                }
                app.setSelected(!app.isSelected());
                boolean hasSelection = fullAppsList.stream().anyMatch(AppModel::isSelected);
                if (!listAdapter.refreshSelectionMode(hasSelection)) {
                    listAdapter.notifyItemChanged(position);
                }
                updateSelectMenuVisibility();
            }

            @Override
            public void onOverflowClick(AppModel app, View anchor) {
                showAppOptionsMenu(app, anchor);
            }
        });
    }

    private void showAppOptionsMenu(AppModel app, View anchor) {
            String packageName = app.getPackageName();

            int accent = sharedPreferences.getInt(KEY_ACCENT, ACCENT_SYSTEM);
            int accentColor = accent == ACCENT_CUSTOM
                    ? sharedPreferences.getInt(KEY_ACCENT_CUSTOM_COLOR, ACCENT_CUSTOM_DEFAULT_COLOR)
                    : resolveColorAttr(androidx.appcompat.R.attr.colorPrimary);

            AppOptionsBottomSheet sheet = AppOptionsBottomSheet.newInstance(
                    app,
                    // A persistent app stays protected whatever its policy says.
                    app.isPersistentApp() ? -1 : app.getPolicyListStatus(),
                    appManager.getHiddenApps().contains(packageName),
                    appManager.supportsBackgroundRestriction(),
                    getBackgroundRestrictionMenuTitle(app),
                    accentColor
            );

            try {
                android.graphics.drawable.Drawable icon = getPackageManager()
                        .getApplicationIcon(packageName);
                sheet.setAppIcon(icon);
            } catch (PackageManager.NameNotFoundException e) {

            }

            sheet.setListener(new AppOptionsBottomSheet.Listener() {
                @Override
                public void onAppInfo() {
                    openAppInfo(packageName);
                }

                @Override
                public void onAppTriggers() {
                    showAppTriggersDialog(app);
                }

                @Override
                public void onUninstall() {
                    showUninstallConfirmation(app);
                }

                @Override
                public void onToggleHiddenSingle() {
                    toggleListMembership(app, "hidden");
                }

                @Override
                public void onStrategyChosen(int strategy) {
                    executor.execute(() -> {
                        AppPolicyQuickChoice.apply(getApplicationContext(), packageName, strategy);
                        handler.post(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            if (!AutoKillOffHint.show(MainActivity.this, strategy, null)) {
                                Toast.makeText(MainActivity.this,
                                        R.string.policy_editor_saved, Toast.LENGTH_SHORT).show();
                            }
                            loadBackgroundApps();
                        });
                    });
                }

                @Override
                public void onToggleHidden(boolean nowChecked) {
                    toggleListMembership(app, "hidden");
                }

                @Override
                public void onToggleBackgroundRestriction(boolean nowChecked) {
                    toggleBackgroundRestriction(app);
                }
            });

            sheet.show(getSupportFragmentManager(), "app_options");
        }


    private void openAppInfo(String packageName) {
        try {
            Intent intent = new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            intent.setData(Uri.parse("package:" + packageName));
            startActivity(intent);
        } catch (Exception e) {

            Toast.makeText(this, getString(R.string.main_open_app_info_error), Toast.LENGTH_SHORT).show();
        }
    }

    private void showUninstallConfirmation(AppModel app) {
        AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.main_uninstall_title, app.getAppName()))
                .setMessage(getString(R.string.main_uninstall_message))
                .setPositiveButton(getString(R.string.main_uninstall_confirm), (d, which) -> {

                    autoKillManager.uninstallPackage(app.getPackageName(), this::loadBackgroundApps);
                })
                .setNegativeButton(getString(R.string.dialog_cancel), null)
                .create();
        dialog.show();
        tintDialogButtons(dialog);
    }

    private void showAppTriggersDialog(AppModel app) {

        AlertDialog loadingDialog = new MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.menu_app_triggers) + ": " + app.getAppName())
                .setMessage(getString(R.string.triggers_loading))
                .setCancelable(true)
                .create();
        loadingDialog.show();

        shellExecutor.execute(() -> {
            try {
                AppTriggersAnalyzer analyzer = new AppTriggersAnalyzer(MainActivity.this, shellManager);
                List<AppTriggersAnalyzer.TriggerInfo> triggers = analyzer.analyze(app.getPackageName());
                AppTriggersAnalyzer.AppStatus status = analyzer.resolveAppStatus(app.getPackageName());
                int aggressionScore = analyzer.calculateAggressionScore(triggers);


                handler.post(() -> {
                    loadingDialog.dismiss();
                    if (binding == null || isFinishing() || isDestroyed()) return;
                    showTriggersResult(app, triggers, status, aggressionScore);
                });
            } catch (Exception e) {

                handler.post(loadingDialog::dismiss);
            }
        });
    }

    private void showSystemScanDialog() {
        AlertDialog loadingDialog = new MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.scansystem_dialog_title))
                .setMessage(getString(R.string.scansystem_scanning))
                .setCancelable(true)
                .create();
        loadingDialog.show();

        List<AppModel> snapshot = fullAppsList.stream()
                .filter(app -> !app.isProtected())
                .filter(app -> !app.isPersistentApp())
                .filter(app -> !app.isWhitelisted())
                .filter(app -> !app.getPackageName().equals(getPackageName()))
                .collect(Collectors.toList());

        shellExecutor.execute(() -> {
            ScanSystem scanner = new ScanSystem(MainActivity.this, shellManager);
            List<ScanSystem.AppLoad> loads = scanner.scan(snapshot);


            handler.post(() -> {
                loadingDialog.dismiss();
                if (binding == null || isFinishing() || isDestroyed()) return;

                if (loads.isEmpty()) {
                    AlertDialog emptyDialog = new MaterialAlertDialogBuilder(this)
                            .setTitle(getString(R.string.scansystem_dialog_title))
                            .setMessage(getString(R.string.scansystem_no_load))
                            .setPositiveButton(getString(R.string.dialog_close), null)
                            .create();
                    emptyDialog.show();
                    tintDialogButtons(emptyDialog);
                    return;
                }

                View dialogView = getLayoutInflater().inflate(R.layout.dialog_system_scan, null);
                androidx.recyclerview.widget.RecyclerView recycler =
                        dialogView.findViewById(R.id.scan_recycler);
                recycler.setLayoutManager(
                        new androidx.recyclerview.widget.LinearLayoutManager(this));
                AlertDialog resultDialog = new MaterialAlertDialogBuilder(this)
                        .setTitle(getString(R.string.scansystem_dialog_title))
                        .setView(dialogView)
                        .setPositiveButton(getString(R.string.dialog_close), null)
                        .create();
                recycler.setAdapter(new ScanResultAdapter(this, loads, packageName -> {
                    // From seeing what an app does to limiting it: its options sheet.
                    for (AppModel app : fullAppsList) {
                        if (app.getPackageName().equals(packageName)) {
                            resultDialog.dismiss();
                            showAppOptionsMenu(app, binding.recyclerView);
                            return;
                        }
                    }
                }));
                resultDialog.show();
                tintDialogButtons(resultDialog);
            });
        });
    }

    private void showTriggersResult(AppModel app, List<AppTriggersAnalyzer.TriggerInfo> triggers,
                                     AppTriggersAnalyzer.AppStatus status, int aggressionScore) {

        View dialogView = getLayoutInflater().inflate(R.layout.dialog_app_triggers, null);
        LinearLayout container = dialogView.findViewById(R.id.triggers_container);

        if (status != null) {
            String statusLabel;
            String statusHint;
            switch (status) {
                case ACTIVE:
                    statusLabel = getString(R.string.triggers_status_active);
                    statusHint  = getString(R.string.app_status_hint_foreground);
                    break;
                case BACKGROUND_SERVICE:
                    statusLabel = getString(R.string.triggers_status_background);
                    statusHint  = getString(R.string.app_status_hint_fgs);
                    break;
                case BACKGROUND:
                    statusLabel = getString(R.string.triggers_status_background);
                    statusHint  = null;
                    break;
                case CACHED_WITH_SERVICE:
                    statusLabel = getString(R.string.triggers_status_cached);
                    statusHint  = getString(R.string.app_status_hint_cached_service);
                    break;
                case CACHED_RECENT:
                    statusLabel = getString(R.string.triggers_status_cached);
                    statusHint  = getString(R.string.app_status_hint_cached_recent);
                    break;
                default:
                    statusLabel = getString(R.string.triggers_status_cached);
                    statusHint  = getString(R.string.app_status_hint_cached_idle);
                    break;
            }

            TextView statusView = new TextView(this);
            String labelPart = getString(R.string.triggers_status_label_prefix);
            String fullText = statusHint != null
                    ? labelPart + " " + statusLabel + "  •  " + statusHint
                    : labelPart + " " + statusLabel;
            SpannableString spannable = new SpannableString(fullText);
            int accent = sharedPreferences.getInt(KEY_ACCENT, ACCENT_SYSTEM);
            int primaryColor = (accent == ACCENT_CUSTOM)
                    ? sharedPreferences.getInt(KEY_ACCENT_CUSTOM_COLOR, ACCENT_CUSTOM_DEFAULT_COLOR)
                    : resolveColorAttr(androidx.appcompat.R.attr.colorPrimary);
            spannable.setSpan(new ForegroundColorSpan(primaryColor), 0, labelPart.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            statusView.setText(spannable);
            statusView.setTextSize(13f);
            float density = getResources().getDisplayMetrics().density;
            LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            statusLp.setMargins(
                    (int) (8 * density),
                    (int) (4 * density),
                    (int) (8 * density),
                    (int) (4 * density));
            statusView.setLayoutParams(statusLp);
            container.addView(statusView);
        }

        TextView scoreView = new TextView(this);
        String scoreLabelPart = getString(R.string.triggers_aggression_label_prefix);
        String scoreFullText = scoreLabelPart + " " + aggressionScore + "/100";
        SpannableString scoreSpannable = new SpannableString(scoreFullText);
        int accentScore = sharedPreferences.getInt(KEY_ACCENT, ACCENT_SYSTEM);
        int scoreColor = (accentScore == ACCENT_CUSTOM)
                ? sharedPreferences.getInt(KEY_ACCENT_CUSTOM_COLOR, ACCENT_CUSTOM_DEFAULT_COLOR)
                : resolveColorAttr(androidx.appcompat.R.attr.colorPrimary);
        scoreSpannable.setSpan(new ForegroundColorSpan(scoreColor), 0, scoreLabelPart.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        scoreView.setText(scoreSpannable);
        scoreView.setTextSize(13f);
        float densityScore = getResources().getDisplayMetrics().density;
        LinearLayout.LayoutParams scoreLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        scoreLp.setMargins(
                (int) (8  * densityScore),
                (int) (4  * densityScore),
                (int) (8  * densityScore),
                (int) (16 * densityScore));
        scoreView.setLayoutParams(scoreLp);
        container.addView(scoreView);

        List<AppTriggersAnalyzer.TriggerInfo> activeNow = new ArrayList<>();
        List<AppTriggersAnalyzer.TriggerInfo> canWake   = new ArrayList<>();
        List<AppTriggersAnalyzer.TriggerInfo> other     = new ArrayList<>();
        for (AppTriggersAnalyzer.TriggerInfo t : triggers) {
            switch (t.group) {
                case ACTIVE_NOW: activeNow.add(t); break;
                case CAN_WAKE:   canWake.add(t);   break;
                default:         other.add(t);     break;
            }
        }

        if (!activeNow.isEmpty()) {
            addSectionHeader(container, getString(R.string.triggers_section_active_now));
            for (AppTriggersAnalyzer.TriggerInfo t : activeNow) addTriggerItem(container, t);
        }
        if (!canWake.isEmpty()) {
            addSectionHeader(container, getString(R.string.triggers_section_can_wake));
            for (AppTriggersAnalyzer.TriggerInfo t : canWake) addTriggerItem(container, t);
        }
        if (!other.isEmpty()) {
            addSectionHeader(container, getString(R.string.triggers_section_other));
            for (AppTriggersAnalyzer.TriggerInfo t : other) addTriggerItem(container, t);
        }

        AlertDialog triggersDialog = new MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.menu_app_triggers) + ": " + app.getAppName())
                .setView(dialogView)
                .setPositiveButton(getString(R.string.dialog_close), null)
                .create();
        triggersDialog.show();
        tintDialogButtons(triggersDialog);
    }

    private void addSectionHeader(LinearLayout container, String title) {
        TextView header = new TextView(this);
        header.setText(title);
        header.setTextSize(12f);
        int accent = sharedPreferences.getInt(KEY_ACCENT, ACCENT_SYSTEM);
        int color = (accent == ACCENT_CUSTOM)
                ? sharedPreferences.getInt(KEY_ACCENT_CUSTOM_COLOR, ACCENT_CUSTOM_DEFAULT_COLOR)
                : resolveColorAttr(androidx.appcompat.R.attr.colorPrimary);
        header.setTextColor(color);
        header.setAllCaps(true);
        header.setTypeface(null, android.graphics.Typeface.BOLD);
        float density = getResources().getDisplayMetrics().density;
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(
                (int) (8  * density),
                (int) (24 * density),
                (int) (8  * density),
                (int) (4  * density));
        header.setLayoutParams(lp);
        container.addView(header);
    }

    private void addTriggerItem(LinearLayout container, AppTriggersAnalyzer.TriggerInfo trigger) {
        View item = getLayoutInflater().inflate(R.layout.item_trigger, container, false);

        TextView categoryView    = item.findViewById(R.id.trigger_category);
        TextView detailView      = item.findViewById(R.id.trigger_detail);
        TextView explanationView = item.findViewById(R.id.trigger_explanation);
        TextView arrowView       = item.findViewById(R.id.trigger_arrow);
        View headerView          = item.findViewById(R.id.trigger_header);

        categoryView.setText(trigger.category);
        detailView.setText(trigger.detail);
        explanationView.setText(trigger.explanation);

        if (trigger.explanation == null || trigger.explanation.isEmpty()) {
            arrowView.setVisibility(View.INVISIBLE);
        } else {
            headerView.setOnClickListener(v -> {
                boolean isExpanded = explanationView.getVisibility() == View.VISIBLE;
                explanationView.setVisibility(isExpanded ? View.GONE : View.VISIBLE);
                arrowView.setText(isExpanded ? "▶" : "▼");
            });
        }

        container.addView(item);
    }

    private int resolveColorAttr(int attr) {
        android.util.TypedValue tv = new android.util.TypedValue();
        getTheme().resolveAttribute(attr, tv, true);
        return tv.data;
    }

    private void tintDialogButtons(AlertDialog dialog) {
        int accent = sharedPreferences.getInt(KEY_ACCENT, ACCENT_SYSTEM);
        if (accent != ACCENT_CUSTOM) return;
        int color = sharedPreferences.getInt(KEY_ACCENT_CUSTOM_COLOR, ACCENT_CUSTOM_DEFAULT_COLOR);
        ColorStateList tint = ColorStateList.valueOf(color);
        Button positive = dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE);
        Button negative = dialog.getButton(android.content.DialogInterface.BUTTON_NEGATIVE);
        Button neutral  = dialog.getButton(android.content.DialogInterface.BUTTON_NEUTRAL);
        if (positive != null) positive.setTextColor(tint);
        if (negative != null) negative.setTextColor(tint);
        if (neutral  != null) neutral.setTextColor(tint);
    }

    private void toggleListMembership(AppModel app, String listType) {
        String packageName = app.getPackageName();
        Set<String> currentSet;
        String addedMsg, removedMsg;

        switch (listType) {
            case "hidden":
                currentSet = appManager.getHiddenApps();
                addedMsg = getString(R.string.main_app_hidden);
                removedMsg = getString(R.string.main_app_visible);
                break;
            default:

                return;
        }

        boolean wasInList = currentSet.contains(packageName);
        if (wasInList) {
            currentSet.remove(packageName);
        } else {
            currentSet.add(packageName);
        }


        switch (listType) {
            case "hidden":
                appManager.saveHiddenApps(currentSet);
                break;
        }

        int adapterPos = -1;
        for (int i = 0; i < appsDataList.size(); i++) {
            if (appsDataList.get(i).getPackageName().equals(packageName)) {
                adapterPos = i;
                break;
            }
        }
        if (adapterPos >= 0) {
            listAdapter.notifyItemChanged(adapterPos);
        }
        Toast.makeText(this, wasInList ? removedMsg : addedMsg, Toast.LENGTH_SHORT).show();
    }

    private void toggleBackgroundRestriction(AppModel app) {
        if (app.needsBackgroundRestrictionReapply()) {
            showOutOfSyncRestrictionDialog(app);
            return;
        }
        if (app.isBackgroundRestrictionExternal()) {
            showExternalRestrictionDialog(app);
            return;
        }
        boolean enableRestriction = !app.isBackgroundRestrictionDesired();
        if (enableRestriction && app.isSystemApp()) {
            AlertDialog warnDialog = new MaterialAlertDialogBuilder(this)
                    .setTitle(getString(R.string.main_system_app_warning_title))
                    .setMessage(getString(R.string.main_system_app_restriction_warning))
                    .setPositiveButton(getString(R.string.dialog_apply), (dialog, which) -> applyBackgroundRestriction(app, true))
                    .setNegativeButton(getString(R.string.dialog_cancel), null)
                    .create();
            warnDialog.show();
            tintDialogButtons(warnDialog);
            return;
        }
        applyBackgroundRestriction(app, enableRestriction);
    }

    private void showOutOfSyncRestrictionDialog(AppModel app) {
        AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.main_restriction_out_of_sync_title))
                .setMessage(getString(R.string.main_restriction_out_of_sync_message, app.getAppName()))
                .setPositiveButton(getString(R.string.main_restriction_resume), (d, which) -> applyBackgroundRestriction(app, true))
                .setNeutralButton(getString(R.string.main_restriction_remove_from_list), (d, which) -> applyBackgroundRestriction(app, false))
                .setNegativeButton(getString(R.string.dialog_cancel), null)
                .create();
        dialog.show();
        tintDialogButtons(dialog);
    }

    private void showExternalRestrictionDialog(AppModel app) {
        AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.main_restriction_external_title))
                .setMessage(getString(R.string.main_restriction_external_message, app.getAppName()))
                .setPositiveButton(getString(R.string.main_restriction_add_to_reappzuku), (d, which) -> applyBackgroundRestriction(app, true))
                .setNeutralButton(getString(R.string.main_restriction_remove), (d, which) -> applyBackgroundRestriction(app, false))
                .setNegativeButton(getString(R.string.dialog_cancel), null)
                .create();
        dialog.show();
        tintDialogButtons(dialog);
    }

    private void applyBackgroundRestriction(AppModel app, boolean enableRestriction) {

        appManager.setBackgroundRestricted(app.getPackageName(), enableRestriction, this::loadBackgroundApps);
    }

    private String getBackgroundRestrictionMenuTitle(AppModel app) {
        if (app.needsBackgroundRestrictionReapply()) {
            return getString(R.string.main_restriction_menu_out_of_sync);
        }
        if (app.isBackgroundRestrictionExternal()) {
            return getString(R.string.main_restriction_menu_external);
        }
        if (app.isBackgroundRestrictionDesired() && !app.isBackgroundRestrictionActualKnown()) {
            return getString(R.string.main_restriction_menu_saved);
        }
        return getString(R.string.main_restriction_menu_default);
    }

    private void showShellAccessUnavailable() {
        if (binding == null || isFinishing() || isDestroyed()) return;
        if (shellAccessSnackbar != null && shellAccessSnackbar.isShown()) return;

        shellAccessSnackbar = Snackbar.make(
                binding.coordinator,
                R.string.service_shizuku_lost_text,
                Snackbar.LENGTH_INDEFINITE);
        shellAccessSnackbar.setAnchorView(binding.bottomNavigation.getRoot());
        shellAccessSnackbar.show();
    }

    private void dismissShellAccessStatus() {
        if (shellAccessSnackbar != null) {
            shellAccessSnackbar.dismiss();
            shellAccessSnackbar = null;
        }
    }

    private void prepareShellAndLoadApps() {
        if (shellPreparationInFlight) {

            // Binder delivery/onResume can race the initial asynchronous probe. A
            // delayed retry preserves that state change instead of dropping it.
            handler.postDelayed(this::prepareShellAndLoadApps, 100L);
            return;
        }
        shellPreparationInFlight = true;
        shellManager.prepareShellBackendAsync(state -> {
            shellPreparationInFlight = false;
            if (binding == null || isFinishing() || isDestroyed()) return;

            if (state.isReady()) {
                dismissShellAccessStatus();
                // Startup, the Shizuku connection and the screen resume all arrive here;
                // one scan is enough, so skip it while one runs or one has just finished.
                boolean justLoaded = hasCompletedAppLoad
                        && SystemClock.elapsedRealtime() - lastLoadFinishedAt < 10_000L;
                if (!loadInFlight && !justLoaded) {
                    loadBackgroundApps();
                }
                return;
            }
            // A lost, denied or still-binding shell cannot prove that zero apps are running.
            hasCompletedAppLoad = false;
            updateEmptyState();
            binding.swiperefreshlayout1.setRefreshing(false);
            if (state.needsPermissionRequest()) {
                dismissShellAccessStatus();
                shellManager.checkShellPermissions();
                return;
            }
            if (state.isWaiting()) {
                dismissShellAccessStatus();
                handler.postDelayed(this::prepareShellAndLoadApps, 500L);
            } else {
                showShellAccessUnavailable();
            }
        });
    }

    private void loadBackgroundApps() {
        loadBackgroundAppsInternal(false);
    }

    /**
     * @param quiet rescan in the background: the list on screen stays as it is,
     *              with no spinner and no partial result, and is replaced when done.
     */
    private void loadBackgroundAppsInternal(boolean quiet) {
        // Permission is necessary but not sufficient for Shizuku. Every scan is
        // gated on an actually executable backend.
        if (!shellManager.isAnyShellReady()) {
            hasCompletedAppLoad = false;
            updateEmptyState();
            ShellBackendState state = shellManager.getBackendState();

            if (binding != null) binding.swiperefreshlayout1.setRefreshing(false);
            prepareShellAndLoadApps();
            return;
        }

        if (loadInFlight) {
            // The running load may have read older data; run once more when it ends.
            reloadRequested = true;
            return;
        }
        loadInFlight = true;
        loadedSettingsKey = currentListSettingsKey();
        if (!quiet) {
            hasCompletedAppLoad = false;
            updateEmptyState();
        }

        final Set<String> selectedPackages = fullAppsList.stream()
                .filter(AppModel::isSelected)
                .map(AppModel::getPackageName)
                .collect(Collectors.toSet());

        executor.execute(() -> {
            AppPolicyListSnapshot policySnapshot =
                    AppPolicyListSnapshot.capture(getApplicationContext());
            appManager.loadBackgroundAppsForMainScreen(
                    quickResult -> {
                        if (quiet) return;
                        applyPolicyListState(quickResult, policySnapshot);
                        applyLoadedAppsList(quickResult, selectedPackages, /* finished= */ false);
                    },
                    fullResult -> {
                        applyPolicyListState(fullResult, policySnapshot);
                        applyLoadedAppsList(fullResult, selectedPackages, /* finished= */ true);
                        loadInFlight = false;
                        if (reloadRequested) {
                            reloadRequested = false;
                            loadBackgroundApps();
                        }
                    });
        });
    }

    /**
     * Setup is offered as a line above the list on a fresh install. It is not
     * opened on its own: the app is usable without it.
     */
    private void updateFirstRunCard() {
        boolean offer = false;
        try {
            android.content.pm.PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            offer = FirstRunPolicy.shouldOffer(
                    sharedPreferences.getBoolean(KEY_FIRST_RUN_DONE, false),
                    info.firstInstallTime, info.lastUpdateTime);
        } catch (PackageManager.NameNotFoundException e) {
            // Cannot happen for the own package; without the times nothing is offered.
        }
        binding.firstRunCard.setVisibility(offer ? View.VISIBLE : View.GONE);
        binding.firstRunCard.setOnClickListener(v ->
                startActivity(new Intent(this, FirstRunActivity.class)));
    }

    /** One line above the list while there is something to recommend; it opens the full screen. */
    private void updateRecommendationsCard() {
        executor.execute(() -> {
            int count = SuggestionLoader.load(getApplicationContext()).size()
                    + RecommendationEffect.loadReady(getApplicationContext()).size();
            handler.post(() -> {
                if (binding == null || isFinishing() || isDestroyed()) return;
                binding.recommendationsCard.setVisibility(count > 0 ? View.VISIBLE : View.GONE);
                binding.recommendationsCard.setText(getString(R.string.recommendations_card, count));
                binding.recommendationsCard.setOnClickListener(v ->
                        startActivity(new Intent(this, RecommendationsActivity.class)));
            });
        });
    }

    private void applyPolicyListState(
            List<AppModel> apps, AppPolicyListSnapshot policySnapshot) {
        if (apps == null || policySnapshot == null) return;
        for (AppModel app : apps) {
            boolean failSafe = app.isProtected() || app.isPersistentApp();
            app.setPolicyListStatus(policySnapshot.resolveStatus(
                    app.getPackageName(), failSafe));
            // The lock follows the effective policy, not the legacy whitelist entry.
            app.setWhitelisted(AppPolicyListState.locksRow(app.getPolicyListStatus(), failSafe));
        }
    }

    private void applyLoadedAppsList(List<AppModel> result, Set<String> selectedPackages, boolean finished) {
        if (binding == null || isFinishing() || isDestroyed()) return;

        fullAppsList.clear();
        fullAppsList.addAll(result);

        for (AppModel app : fullAppsList) {
            if (selectedPackages.contains(app.getPackageName()) && !app.isProtected()) {
                app.setSelected(true);
            }
        }

        if (finished) hasCompletedAppLoad = true;
        if (finished) lastLoadFinishedAt = SystemClock.elapsedRealtime();
        filterApps(currentSearchQuery);
        binding.runningApps.setText(getString(R.string.main_active_apps_count, fullAppsList.size()));
        if (finished) {
            binding.swiperefreshlayout1.setRefreshing(false);        }
        cpuMonitor.refreshAppsList(fullAppsList);
    }

    private void filterApps(String query) {
        currentSearchQuery = query != null ? query : "";
        appsDataList.clear();

        Locale labelLocale = Locale.getDefault();
        String labelQuery = currentSearchQuery.toLowerCase(labelLocale);
        String packageQuery = currentSearchQuery.toLowerCase(Locale.ROOT);
        boolean hasQuery = !currentSearchQuery.isEmpty();

        for (AppModel app : fullAppsList) {
            boolean matchesQuery = !hasQuery
                    || app.getAppName().toLowerCase(labelLocale).contains(labelQuery)
                    || app.getPackageName().toLowerCase(Locale.ROOT).contains(packageQuery);
            boolean matchesPolicy = AppPolicyListState.matchesFilter(
                    currentPolicyFilterMask, app.getPolicyListStatus());
            if (matchesQuery && matchesPolicy) {
                appsDataList.add(app);
            }
        }

        appManager.sortAppList(appsDataList, currentSortMode);
        listAdapter.submitList(new ArrayList<>(appsDataList));
        updateEmptyState();
        updateSelectMenuVisibility();
    }

    private void updateEmptyState() {
        if (binding == null) return;
        AppListEmptyStatePolicy.State state = AppListEmptyStatePolicy.resolve(
                hasCompletedAppLoad, fullAppsList.size(), appsDataList.size());
        if (state == AppListEmptyStatePolicy.State.HIDDEN) {
            binding.mainListEmptyState.setVisibility(View.GONE);
            return;
        }
        binding.mainListEmptyState.setText(state == AppListEmptyStatePolicy.State.NO_RUNNING_APPS
                ? R.string.main_list_empty_running
                : R.string.main_list_empty_filtered);
        binding.mainListEmptyState.setVisibility(View.VISIBLE);
    }

    private void killSelectedApps() {
        List<String> packagesToKill = fullAppsList.stream()
                .filter(AppModel::isSelected)
                .map(AppModel::getPackageName)
                .collect(Collectors.toList());


        binding.killButton.setVisibility(View.GONE);
        binding.bottomNavigation.getRoot().setVisibility(View.VISIBLE);

        for (AppModel app : fullAppsList) {
            app.setSelected(false);
        }
        listAdapter.submitList(new ArrayList<>(appsDataList));

        autoKillManager.killPackages(packagesToKill, () -> {
            loadBackgroundApps();
        });
    }

    private void updateKillButtonText() {
        long count = fullAppsList.stream().filter(AppModel::isSelected).count();
        binding.killButton.setText(count >= 2
                ? getString(R.string.fab_kill_apps) + " (" + count + ")"
                : getString(R.string.fab_kill_app) + " (" + count + ")");
    }

    private void updateSelectMenuVisibility() {
        boolean hasSelection = fullAppsList.stream().anyMatch(AppModel::isSelected);
        if (hasSelection) {
            binding.bottomNavigation.getRoot().setVisibility(View.GONE);
            setKillButtonBottomMargin(currentNavBarHeight);
            binding.killButton.setVisibility(View.VISIBLE);
            updateKillButtonText();
        } else {
            binding.killButton.setVisibility(View.GONE);
            setKillButtonBottomMargin(0);
            binding.bottomNavigation.getRoot().setVisibility(View.VISIBLE);
        }
        updateSelectAllMenuItem();
    }

    private void updateSelectAllMenuItem() {
        if (selectAllMenuItem == null) return;
        boolean hasSelection = fullAppsList.stream().anyMatch(AppModel::isSelected);
        if (hasSelection) {
            selectAllMenuItem.setIcon(R.drawable.ic_unselect_all);
            selectAllMenuItem.setTitle(getString(R.string.menu_deselect_all));
        } else {
            selectAllMenuItem.setIcon(R.drawable.ic_select_all);
            selectAllMenuItem.setTitle(getString(R.string.menu_select_all));
        }
        tintMenuItem(selectAllMenuItem);
    }

    @Override
    protected void onResume() {
        super.onResume();

        setupBottomNavigation();

        int newAccent = sharedPreferences.getInt(KEY_ACCENT, ACCENT_SYSTEM);
        boolean newIsAmoled = sharedPreferences.getBoolean(KEY_AMOLED, false);
        int newCustomColor = sharedPreferences.getInt(KEY_ACCENT_CUSTOM_COLOR, ACCENT_CUSTOM_DEFAULT_COLOR);
        int newOnColor = sharedPreferences.getInt(KEY_ACCENT_ON_COLOR, ACCENT_ON_WHITE);
        if (newAccent != appliedAccent || newIsAmoled != appliedIsAmoled
                || (newAccent == ACCENT_CUSTOM && newCustomColor != appliedCustomColor)
                || (newAccent == ACCENT_CUSTOM && newOnColor != appliedOnColor)) {

            recreate();
            return;
        }
        loadSettingsAndApplyToManager();
        ensureServiceRunning();
        refreshListOnResume();
        // Queued behind the list load, which shares the executor.
        updateRecommendationsCard();
        updateFirstRunCard();
        cpuMonitor.startMonitoring();
        ramMonitor.startMonitoring();
    }

    @Override
    protected void onPause() {
        super.onPause();

        cpuMonitor.stopMonitoring();
        ramMonitor.pauseMonitoring();
    }

    /** What decides which rows the list holds and in which order. */
    private int currentListSettingsKey() {
        return java.util.Objects.hash(
                sharedPreferences.getBoolean(KEY_SHOW_SYSTEM_APPS, false),
                sharedPreferences.getBoolean(KEY_SHOW_PERSISTENT_APPS, false),
                currentSortMode,
                currentPolicyFilterMask);
    }

    /**
     * Coming back to the app must not start a scan every time. The list that is
     * already there is shown at once; it is rescanned silently only when it is
     * stale or when a setting that changes its rows was changed. Pull down to
     * refresh at any time.
     */
    private void refreshListOnResume() {
        boolean settingsChanged = loadedSettingsKey != currentListSettingsKey();
        boolean stale = SystemClock.elapsedRealtime() - lastLoadFinishedAt > LIST_STALE_MS;
        if (hasCompletedAppLoad && !settingsChanged && !stale) {
            refreshPolicyBadgesQuietly();
            return;
        }
        if (loadInFlight && !settingsChanged) {
            return;
        }
        loadBackgroundAppsInternal(hasCompletedAppLoad && !fullAppsList.isEmpty());
    }

    /** Badges follow the policy screens; reading them needs no app scan. */
    private void refreshPolicyBadgesQuietly() {
        executor.execute(() -> {
            AppPolicyListSnapshot snapshot = AppPolicyListSnapshot.capture(getApplicationContext());
            handler.post(() -> {
                if (binding == null || isFinishing() || isDestroyed()) return;
                applyPolicyListState(fullAppsList, snapshot);
                filterApps(currentSearchQuery);
            });
        });
    }

    /** The row goes at once; one quiet rescan a moment later corrects it if the stop failed. */
    private void onAppKilled(String packageName) {
        if (binding == null || isFinishing() || isDestroyed()) return;
        if (fullAppsList.removeIf(a -> a.getPackageName().equals(packageName))) {
            filterApps(currentSearchQuery);
            binding.runningApps.setText(getString(R.string.main_active_apps_count, fullAppsList.size()));
            cpuMonitor.refreshAppsList(fullAppsList);
        }
        handler.removeCallbacks(quietReconcile);
        handler.postDelayed(quietReconcile, KILL_RECONCILE_DELAY_MS);
    }

    private void ensureServiceRunning() {
        if (sharedPreferences.getBoolean(KEY_AUTO_KILL_ENABLED, false)
                && !ShappkyService.isRunning()) {

            Intent intent = new Intent(this, ShappkyService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent);
            } else {
                startService(intent);
            }
        }
    }

    private void loadSettingsAndApplyToManager() {
        boolean showSystemApps = sharedPreferences.getBoolean(KEY_SHOW_SYSTEM_APPS, false);
        boolean showPersistentApps = sharedPreferences.getBoolean(KEY_SHOW_PERSISTENT_APPS, false);
        currentSortMode = sharedPreferences.getInt(KEY_SORT_MODE, AppConstants.SORT_MODE_DEFAULT);
        currentPolicyFilterMask = AppPolicyListState.sanitizeFilterMask(
                sharedPreferences.getInt(
                        KEY_MAIN_POLICY_FILTER_MASK, AppPolicyListState.FILTER_NONE));
        appManager.setShowSystemApps(showSystemApps);
        appManager.setShowPersistentApps(showPersistentApps);
    }

    private void selectAll() {
        // Search and policy filters must not silently select off-screen apps.
        // Earlier individual selections persist until explicitly deselected.
        AppListBulkSelectionPolicy.selectVisible(appsDataList);
        listAdapter.submitList(new ArrayList<>(appsDataList));
        updateSelectMenuVisibility();
    }

    private void unselectAll() {
        // Clear even selections made before the currently active filter.
        for (AppModel app : fullAppsList) {
            app.setSelected(false);
        }
        listAdapter.submitList(new ArrayList<>(appsDataList));
        updateSelectMenuVisibility();
    }

    private void tintMenuItem(MenuItem item) {
        if (item == null || item.getIcon() == null) return;
        item.getIcon().setTint(isLightAccent() ? android.graphics.Color.BLACK : android.graphics.Color.WHITE);
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.main, menu);

        selectAllMenuItem = menu.findItem(R.id.action_select_all);

        applyToolbarIconTint(menu);

        MenuItem searchItem = menu.findItem(R.id.action_search);
        SearchView searchView = (SearchView) searchItem.getActionView();
        searchView.setQueryHint(getString(R.string.main_search_hint));
        searchView.setOnQueryTextListener(new SearchView.OnQueryTextListener() {
            @Override
            public boolean onQueryTextSubmit(String query) {
                filterApps(query);
                return true;
            }

            @Override
            public boolean onQueryTextChange(String newText) {
                filterApps(newText);
                return true;
            }
        });
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        int itemId = item.getItemId();
        if (itemId == R.id.action_select_all) {
            boolean hasSelection = fullAppsList.stream().anyMatch(AppModel::isSelected);
            if (hasSelection) {
                unselectAll();
            } else {
                selectAll();
            }
            return true;
        } else if (itemId == R.id.action_sort) {
            showSortDialog();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void showSortDialog() {
        int dp8  = (int) (getResources().getDisplayMetrics().density * 8);
        int dp16 = (int) (getResources().getDisplayMetrics().density * 16);

        int accent = sharedPreferences.getInt(KEY_ACCENT, ACCENT_SYSTEM);
        boolean isCustomAccent = accent == ACCENT_CUSTOM;
        android.content.res.ColorStateList accentTint = isCustomAccent
                ? android.content.res.ColorStateList.valueOf(
                        sharedPreferences.getInt(KEY_ACCENT_CUSTOM_COLOR, ACCENT_CUSTOM_DEFAULT_COLOR))
                : null;

        LinearLayout.LayoutParams fullWidth = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(0, dp8, 0, dp8);

        android.widget.RadioGroup radioGroup = new android.widget.RadioGroup(this);
        radioGroup.setOrientation(android.widget.RadioGroup.VERTICAL);
        radioGroup.setLayoutParams(fullWidth);

        int[][] sortModes = {
            { AppConstants.SORT_MODE_DEFAULT,   R.string.sort_default   },
            { AppConstants.SORT_MODE_RAM_DESC,  R.string.sort_ram_desc  },
            { AppConstants.SORT_MODE_RAM_ASC,   R.string.sort_ram_asc   },
            { AppConstants.SORT_MODE_CPU_DESC,  R.string.sort_cpu_desc  },
            { AppConstants.SORT_MODE_CPU_ASC,   R.string.sort_cpu_asc   },
            { AppConstants.SORT_MODE_NAME_ASC,  R.string.sort_name_asc  },
            { AppConstants.SORT_MODE_NAME_DESC, R.string.sort_name_desc },
        };

        int checkedRadioId = -1;
        for (int[] entry : sortModes) {
            int sortMode = entry[0];
            android.widget.RadioButton rb = new android.widget.RadioButton(this);
            rb.setId(1000 + sortMode);
            rb.setText(getString(entry[1]));
            rb.setPadding(dp16, dp8, dp16, dp8);
            rb.setLayoutParams(fullWidth);
            if (accentTint != null) rb.setButtonTintList(accentTint);
            radioGroup.addView(rb);
            if (sortMode == currentSortMode) checkedRadioId = rb.getId();
        }
        if (checkedRadioId != -1) radioGroup.check(checkedRadioId);
        root.addView(radioGroup);

        View divider = new View(this);
        LinearLayout.LayoutParams dividerParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 1);
        dividerParams.setMargins(0, dp8, 0, dp8);
        divider.setLayoutParams(dividerParams);
        android.util.TypedValue tv = new android.util.TypedValue();
        getTheme().resolveAttribute(android.R.attr.colorControlHighlight, tv, true);
        divider.setBackgroundColor(tv.data);
        root.addView(divider);

        CheckBox checkboxSystem = new CheckBox(this);
        checkboxSystem.setText(getString(R.string.settings_show_system_apps_title));
        checkboxSystem.setPadding(dp16, dp8, dp16, dp8);
        checkboxSystem.setLayoutParams(fullWidth);
        checkboxSystem.setChecked(sharedPreferences.getBoolean(KEY_SHOW_SYSTEM_APPS, false));
        if (accentTint != null) checkboxSystem.setButtonTintList(accentTint);
        root.addView(checkboxSystem);

        CheckBox checkboxPersistent = new CheckBox(this);
        checkboxPersistent.setText(getString(R.string.settings_show_persistent_apps_title));
        checkboxPersistent.setPadding(dp16, dp8, dp16, dp8);
        checkboxPersistent.setLayoutParams(fullWidth);
        checkboxPersistent.setChecked(sharedPreferences.getBoolean(KEY_SHOW_PERSISTENT_APPS, false));
        if (accentTint != null) checkboxPersistent.setButtonTintList(accentTint);
        root.addView(checkboxPersistent);

        View policyDivider = new View(this);
        LinearLayout.LayoutParams policyDividerParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 1);
        policyDividerParams.setMargins(0, dp8, 0, dp8);
        policyDivider.setLayoutParams(policyDividerParams);
        policyDivider.setBackgroundColor(tv.data);
        root.addView(policyDivider);

        TextView policyFilterTitle = new TextView(this);
        policyFilterTitle.setText(R.string.policy_filter_section_title);
        policyFilterTitle.setTextColor(themeColor(com.google.android.material.R.attr.colorOnSurfaceVariant));
        policyFilterTitle.setTextSize(13);
        policyFilterTitle.setPadding(dp16, dp8, dp16, dp8);
        root.addView(policyFilterTitle);

        int[][] policyFilters = {
                { AppPolicyListState.FILTER_MANAGED, R.string.policy_filter_managed },
                { AppPolicyListState.FILTER_SMART, R.string.policy_filter_smart },
                { AppPolicyListState.FILTER_IMMEDIATE, R.string.policy_filter_immediate },
                { AppPolicyListState.FILTER_PROTECTED, R.string.policy_filter_protected },
                { AppPolicyListState.FILTER_NEEDS_SETUP, R.string.policy_filter_needs_setup }
        };
        List<CheckBox> policyFilterChecks = new ArrayList<>();
        for (int[] filter : policyFilters) {
            CheckBox checkBox = new CheckBox(this);
            checkBox.setText(filter[1]);
            checkBox.setPadding(dp16, dp8, dp16, dp8);
            checkBox.setLayoutParams(fullWidth);
            checkBox.setChecked((currentPolicyFilterMask & filter[0]) != 0);
            if (accentTint != null) checkBox.setButtonTintList(accentTint);
            root.addView(checkBox);
            policyFilterChecks.add(checkBox);
        }

        checkboxSystem.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isChecked && !sharedPreferences.getBoolean("system_apps_warning_shown", false)) {
                buttonView.setChecked(false);
                AlertDialog warnDialog = new MaterialAlertDialogBuilder(this)
                        .setTitle(getString(R.string.settings_system_apps_warning_title))
                        .setMessage(getString(R.string.settings_system_apps_warning_message))
                        .setPositiveButton(getString(R.string.settings_system_apps_i_understand), (d, w) -> {
                            sharedPreferences.edit()
                                    .putBoolean("system_apps_warning_shown", true)
                                    .apply();
                            buttonView.setChecked(true);
                        })
                        .setNegativeButton(getString(R.string.dialog_cancel), null)
                        .create();
                warnDialog.show();
                tintDialogButtons(warnDialog);
            }
        });

        android.widget.ScrollView scrollView = new android.widget.ScrollView(this);
        scrollView.addView(root);

        AlertDialog sortDialog = new MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.sort_filter_title))
                .setView(scrollView)
                .setPositiveButton(getString(R.string.dialog_apply), (dialog, which) -> {
                    int checkedId = radioGroup.getCheckedRadioButtonId();
                    int newSortMode = (checkedId != -1) ? (checkedId - 1000) : AppConstants.SORT_MODE_DEFAULT;

                    currentSortMode = newSortMode;
                    int newPolicyFilterMask = AppPolicyListState.FILTER_NONE;
                    for (int i = 0; i < policyFilters.length; i++) {
                        if (policyFilterChecks.get(i).isChecked()) {
                            newPolicyFilterMask |= policyFilters[i][0];
                        }
                    }
                    currentPolicyFilterMask =
                            AppPolicyListState.sanitizeFilterMask(newPolicyFilterMask);

                    sharedPreferences.edit()
                            .putInt(KEY_SORT_MODE, newSortMode)
                            .putInt(KEY_MAIN_POLICY_FILTER_MASK, currentPolicyFilterMask)
                            .putBoolean(KEY_SHOW_SYSTEM_APPS, checkboxSystem.isChecked())
                            .putBoolean(KEY_SHOW_PERSISTENT_APPS, checkboxPersistent.isChecked())
                            .apply();

                    loadSettingsAndApplyToManager();
                    loadBackgroundApps();
                })
                .setNegativeButton(getString(R.string.dialog_cancel), null)
                .create();

        sortDialog.show();
        tintDialogButtons(sortDialog);
    }

    private void applyToolbarIconTint(Menu menu) {
        int accent = sharedPreferences.getInt(KEY_ACCENT, ACCENT_SYSTEM);
        int color;
        if (accent == ACCENT_CUSTOM) {
            color = sharedPreferences.getInt(KEY_ACCENT_ON_COLOR, ACCENT_ON_WHITE) == ACCENT_ON_BLACK
                    ? Color.BLACK : Color.WHITE;
        } else {
            color = isLightAccent() ? Color.BLACK : Color.WHITE;
        }

        int[] iconIds = {R.id.action_search, R.id.action_sort, R.id.action_select_all};
        for (int id : iconIds) {
            MenuItem menuItem = menu.findItem(id);
            if (menuItem != null && menuItem.getIcon() != null) {
                menuItem.getIcon().setTint(color);
            }
        }
        binding.toolbar.setTitleTextColor(color);
    }
}