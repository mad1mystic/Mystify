package com.gree1d.reappzuku.manager;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;
import androidx.work.BackoffPolicy;
import androidx.work.Constraints;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import com.gree1d.reappzuku.R;
import com.gree1d.reappzuku.core.ReleaseAssetPolicy;
import com.gree1d.reappzuku.core.ReleaseMetadataPolicy;
import com.gree1d.reappzuku.core.ReleaseVersion;
import com.gree1d.reappzuku.service.UpdateCheckWorker;
import static com.gree1d.reappzuku.core.AppConstants.*;
import static com.gree1d.reappzuku.core.PreferenceKeys.*;

import io.noties.markwon.Markwon;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public class UpdateChecker {


    static final String GITHUB_API_URL =
            "https://api.github.com/repos/HyperCriSiS/ReAppzuku/releases?per_page=20";
    private static final String RELEASES_URL =
            "https://github.com/HyperCriSiS/ReAppzuku/releases";

    private static final String CHANNEL_ID = "reappzuku_updates";
    private static final int    NOTIF_ID   = 9001;

    private static final int CONNECT_TIMEOUT_MS = 8_000;
    private static final int READ_TIMEOUT_MS    = 8_000;

    private static final String WORK_NAME           = "update_check_periodic";
    private static final long   CHECK_INTERVAL_HOURS = 12;
    private static final long   RETRY_BACKOFF_MINS   = 5;

    /** Update checks are off: this removes the 12-hour job that earlier versions queued. */
    public static void cancelPeriodicCheck(Context context) {
        WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME);
    }

    public static void schedulePeriodicCheck(Context context) {
        Constraints constraints = new Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build();

        PeriodicWorkRequest request = new PeriodicWorkRequest.Builder(
                UpdateCheckWorker.class,
                CHECK_INTERVAL_HOURS, TimeUnit.HOURS)
                .setConstraints(constraints)
                .setBackoffCriteria(
                        BackoffPolicy.LINEAR,
                        RETRY_BACKOFF_MINS, TimeUnit.MINUTES)
                .build();

        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request);


    }

    public static void checkForUpdatesManual(Context context, SharedPreferences prefs) {
        ExecutorService exec = Executors.newSingleThreadExecutor();
        Handler main = new Handler(Looper.getMainLooper());

        exec.execute(() -> {
            ReleaseInfo info = fetchLatestRelease();
            String currentVersion = getAppVersion(context);

            main.post(() -> {
                if (info == null) {
                    showToast(context, context.getString(R.string.update_check_failed));
                    return;
                }
                if (isNewer(info.tagName, currentVersion)) {
                    showUpdateDialog(context, info, prefs);
                } else {
                    showToast(context, context.getString(R.string.update_up_to_date, currentVersion));
                }
            });
        });
    }

    public static ReleaseInfo fetchLatestRelease() {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(GITHUB_API_URL);
            conn = (HttpURLConnection) url.openConnection();
            // Do not follow a redirect to an untrusted metadata host.
            conn.setInstanceFollowRedirects(false);
            conn.setRequestProperty("Accept", "application/vnd.github+json");
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);

            if (conn.getResponseCode() != HttpURLConnection.HTTP_OK) {
                return null;
            }

            String payload;
            try (InputStreamReader reader = new InputStreamReader(
                    conn.getInputStream(), java.nio.charset.StandardCharsets.UTF_8)) {
                payload = ReleaseMetadataPolicy.readBoundedJson(reader);
            }

            JSONArray releases = new JSONArray(payload);
            java.util.List<ReleaseMetadataPolicy.Release> candidates =
                    new java.util.ArrayList<>();
            for (int i = 0; i < Math.min(releases.length(), 20); i++) {
                JSONObject json = releases.optJSONObject(i);
                if (json == null) continue;
                // Unknown or malformed flags cannot make a release stable.
                Object draftFlag = json.opt("draft");
                Object preFlag = json.opt("prerelease");
                boolean draft = draftFlag != null && !Boolean.FALSE.equals(draftFlag);
                boolean prerelease = preFlag != null && !Boolean.FALSE.equals(preFlag);
                String rawTag = json.optString("tag_name", "");
                String body = json.optString("body", "");
                if (body.length() > ReleaseMetadataPolicy.MAX_CHANGELOG_CHARS) {
                    body = body.substring(0, ReleaseMetadataPolicy.MAX_CHANGELOG_CHARS);
                }

                java.util.List<ReleaseMetadataPolicy.Asset> assets =
                        new java.util.ArrayList<>();
                JSONArray assetData = json.optJSONArray("assets");
                if (assetData != null) {
                    for (int j = 0; j < Math.min(assetData.length(), 64); j++) {
                        JSONObject asset = assetData.optJSONObject(j);
                        if (asset == null) continue;
                        assets.add(new ReleaseMetadataPolicy.Asset(
                                asset.optString("name", ""),
                                asset.optString("browser_download_url", "")));
                    }
                }
                candidates.add(new ReleaseMetadataPolicy.Release(
                        rawTag, body, draft, prerelease, assets));
            }

            ReleaseMetadataPolicy.Selection chosen =
                    ReleaseMetadataPolicy.selectNewest(candidates);
            return new ReleaseInfo(chosen.tagName, chosen.changelog,
                    chosen.downloadUrl, chosen.releasePageUrl);
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    public static boolean isNewer(String remote, String local) {
        return ReleaseVersion.isNewer(remote, local);
    }

    public static String getAppVersion(Context context) {
        try {
            return context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {

            return "0.0.0";
        }
    }

    public static void postUpdateNotification(Context context, ReleaseInfo info) {
        NotificationManager nm =
                (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID,
                    "App Updates",
                    NotificationManager.IMPORTANCE_DEFAULT);
            ch.setDescription("Notifications about new ReAppzuku releases");
            nm.createNotificationChannel(ch);
        }

        Intent openIntent = new Intent(Intent.ACTION_VIEW, Uri.parse(info.downloadUrl));
        PendingIntent pi = PendingIntent.getActivity(
                context, 0, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        NotificationCompat.Builder builder = new NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_shappky)
                .setContentTitle("ReAppzuku " + info.tagName + " available")
                .setContentText("Tap to download the latest release")
                .setStyle(new NotificationCompat.BigTextStyle()
                        .bigText(info.changelog.isEmpty()
                                ? "Tap to download the latest release"
                                : info.changelog))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {

                return;
            }
        }

        nm.notify(NOTIF_ID, builder.build());
    }

    private static void showUpdateDialog(Context context, ReleaseInfo info, SharedPreferences prefs) {
        String bodyMd = info.changelog.isEmpty()
                ? "Version " + info.tagName + " is available."
                : "Version " + info.tagName + " is available.\n\n" + stripGitHubAlerts(info.changelog);

        Markwon markwon = Markwon.create(context);
        TextView messageView = new TextView(context);
        int px16 = (int) (16 * context.getResources().getDisplayMetrics().density);
        int px8  = (int) (8  * context.getResources().getDisplayMetrics().density);
        messageView.setPadding(px16, px8, px16, px8);
        messageView.setMovementMethod(android.text.method.LinkMovementMethod.getInstance());
        try {
            markwon.setMarkdown(messageView, bodyMd);
        } catch (Exception e) {

            messageView.setText(bodyMd);
        }

        ScrollView scrollView = new ScrollView(context);
        scrollView.addView(messageView);

        int accent = prefs.getInt(KEY_ACCENT, ACCENT_SYSTEM);
        boolean isCustomAccent = accent == ACCENT_CUSTOM;
        int onColor = prefs.getInt(KEY_ACCENT_ON_COLOR, ACCENT_ON_WHITE);
        int btnColor = isCustomAccent
                ? ((onColor == ACCENT_ON_BLACK) ? android.graphics.Color.BLACK : android.graphics.Color.WHITE)
                : ContextCompat.getColor(context, R.color.dialog_button_text);

        AlertDialog dialog = new MaterialAlertDialogBuilder(context)
                .setTitle(context.getString(R.string.update_dialog_title))
                .setView(scrollView)
                .setPositiveButton(context.getString(R.string.update_dialog_download), (d, w) -> {
                    d.dismiss();
                    try {
                        context.startActivity(new Intent(
                                Intent.ACTION_VIEW, Uri.parse(info.releasePageUrl)));
                    } catch (Exception e) {

                    }
                })
                .setNegativeButton(context.getString(R.string.update_dialog_close), null)
                .create();

        dialog.show();

        if (dialog.getButton(AlertDialog.BUTTON_POSITIVE) != null)
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(btnColor);
        if (dialog.getButton(AlertDialog.BUTTON_NEGATIVE) != null)
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(btnColor);
    }

    private static void showToast(Context context, String message) {
        new Handler(Looper.getMainLooper()).post(() ->
                android.widget.Toast.makeText(context, message,
                        android.widget.Toast.LENGTH_SHORT).show());
    }

    private static String stripGitHubAlerts(String markdown) {
        if (markdown == null) return "";
        return markdown
                .replaceAll("(?m)^> \\[!(NOTE|WARNING|TIP|IMPORTANT|CAUTION)][ \\t]*\\r?\\n?", "")
                .replaceAll("(?m)^> ?", "")
                .replaceAll("\\n{3,}", "\\n\\n")
                .trim();
    }

    public static class ReleaseInfo {
        public final String tagName;
        public final String changelog;
        public final String downloadUrl;
        public final String releasePageUrl;

        ReleaseInfo(String tagName, String changelog, String downloadUrl, String releasePageUrl) {
            this.tagName        = tagName;
            this.changelog      = changelog;
            this.downloadUrl    = downloadUrl;
            this.releasePageUrl = releasePageUrl;
        }
    }
}