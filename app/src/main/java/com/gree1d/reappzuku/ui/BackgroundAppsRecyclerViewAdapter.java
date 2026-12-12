package com.gree1d.reappzuku.ui;

import android.content.Context;
import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.gree1d.reappzuku.databinding.ItemBinding;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import com.gree1d.reappzuku.utils.AppModel;
import com.gree1d.reappzuku.utils.FocusHighlightUtil;
import com.gree1d.reappzuku.R;
import com.gree1d.reappzuku.core.PreferenceKeys;
import com.gree1d.reappzuku.core.AppPolicyListState;

public class BackgroundAppsRecyclerViewAdapter extends RecyclerView.Adapter<BackgroundAppsRecyclerViewAdapter.ViewHolder> {

    /** A second tap inside this window force-stops; otherwise the first tap opens the options. */
    private static final long DOUBLE_TAP_MS = 250L;

    private final Context context;
    private OnAppActionListener actionListener;
    private final List<AppModel> items = new ArrayList<>();
    /** The CPU text each row shows, in the order of {@link #items}. */
    private final List<String> shownCpu = new java.util.ArrayList<>();
    private RecyclerView recyclerView;
    private boolean selectionMode = false;

    public interface OnAppActionListener {
        void onKillApp(AppModel app, int position);
        void onAppClick(AppModel app, int position);
        void onOverflowClick(AppModel app, View anchor);
    }

    public BackgroundAppsRecyclerViewAdapter(Context context) {
        this.context = context;
    }

    public void setOnAppActionListener(OnAppActionListener listener) {
        this.actionListener = listener;
    }

    public void submitList(List<AppModel> list) {
        items.clear();
        if (list != null) items.addAll(list);
        selectionMode = items.stream().anyMatch(AppModel::isSelected);
        rememberCpu();
        notifyDataSetChanged();
    }

    /**
     * Called on every CPU poll. With the same apps in the same order only the
     * rows whose CPU text changed are touched, and the text is set on the row
     * that is on screen. Rebinding the list on every poll kept the main thread
     * and the renderer busy all the time, although most rows never change; a
     * change notification still ran the item animator for a quarter second.
     */
    public void updateCpu(List<AppModel> list) {
        if (!items.equals(list)) {
            items.clear();
            if (list != null) items.addAll(list);
            rememberCpu();
            notifyDataSetChanged();
            return;
        }
        for (int i = 0; i < items.size(); i++) {
            String cpu = items.get(i).getCpuUsage();
            if (!java.util.Objects.equals(cpu, shownCpu.get(i))) {
                shownCpu.set(i, cpu);
                RecyclerView.ViewHolder holder = recyclerView == null
                        ? null : recyclerView.findViewHolderForAdapterPosition(i);
                // A row that is not on screen reads the text from the app when it is bound.
                if (holder instanceof ViewHolder) {
                    ((ViewHolder) holder).binding.appCpu.setText(cpu != null ? cpu : "");
                }
            }
        }
    }

    @Override
    public void onAttachedToRecyclerView(@NonNull RecyclerView recyclerView) {
        this.recyclerView = recyclerView;
    }

    @Override
    public void onDetachedFromRecyclerView(@NonNull RecyclerView recyclerView) {
        this.recyclerView = null;
    }

    private void rememberCpu() {
        shownCpu.clear();
        for (AppModel app : items) shownCpu.add(app.getCpuUsage());
    }

    public List<AppModel> getCurrentList() {
        return items;
    }

    public boolean refreshSelectionMode(boolean hasSelection) {
        if (hasSelection != selectionMode) {
            selectionMode = hasSelection;
            notifyDataSetChanged();
            return true;
        }
        return false;
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ItemBinding binding = ItemBinding.inflate(LayoutInflater.from(context), parent, false);
        return new ViewHolder(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        holder.bind(items.get(position), position);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position,
                                 @NonNull List<Object> payloads) {
        if (!payloads.isEmpty() && payloads.contains("cpu")) {
            AppModel app = items.get(position);
            String cpuText = app.getCpuUsage();
            holder.binding.appCpu.setText(cpuText != null ? cpuText : "");
        } else {
            onBindViewHolder(holder, position);
        }
    }

    class ViewHolder extends RecyclerView.ViewHolder {
        private final ItemBinding binding;
        private Runnable pendingSingleTap;
        private long lastTapAt;

        ViewHolder(ItemBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        void bind(AppModel app, int position) {
            if (pendingSingleTap != null) {
                binding.linear1.removeCallbacks(pendingSingleTap);
                pendingSingleTap = null;
            }
            lastTapAt = 0L;
            binding.appName.setText(app.getAppName());
            binding.appPkg.setText(app.getPackageName());

            String ramText = app.getAppRam();
            if (ramText != null && !ramText.isEmpty()) {
                binding.appRam.setText(context.getString(R.string.app_ram_label, ramText));
            } else {
                binding.appRam.setText("");
            }

            String cpuText = app.getCpuUsage();
            binding.appCpu.setText(cpuText != null ? cpuText : "");

            binding.appIcon.setImageDrawable(app.getAppIcon());

            boolean persistent = app.isPersistentApp();
            binding.badgePersistent.setVisibility(persistent ? View.VISIBLE : View.GONE);
            binding.badgeSystem.setVisibility(!persistent && app.isSystemApp() ? View.VISIBLE : View.GONE);
            bindPolicyBadge(app);

            // The lock stands for protected apps; the badge text is not shown for them.
            boolean lockShown = app.isProtected()
                    || app.getPolicyListStatus() == AppPolicyListState.STATUS_PROTECTED;
            binding.protectedIcon.setVisibility(lockShown ? View.VISIBLE : View.GONE);
            binding.protectedIcon.setContentDescription(context.getString(R.string.a11y_protected_app));

            boolean isTimerFreeze = context.getSharedPreferences(PreferenceKeys.PREFERENCES_NAME, Context.MODE_PRIVATE)
                    .getStringSet(PreferenceKeys.KEY_SLEEP_MODE_APPS, Collections.emptySet())
                    .contains(app.getPackageName());
            if (isTimerFreeze) {
                binding.statusIcon.setImageResource(R.drawable.ic_freeze);
                binding.statusIcon.setContentDescription(context.getString(R.string.a11y_sleep_mode_app));
                binding.statusIcon.setVisibility(View.VISIBLE);
            } else if (app.isWhitelisted()) {
                binding.statusIcon.setImageResource(R.drawable.ic_whitelist);
                binding.statusIcon.setContentDescription(context.getString(R.string.a11y_whitelisted_app));
                binding.statusIcon.setVisibility(View.VISIBLE);
            } else {
                binding.statusIcon.setVisibility(View.GONE);
            }

            binding.linear1.setSelected(false);
            binding.linearOverflow.setVisibility(View.GONE);

            itemView.setOnClickListener(null);
            itemView.setOnLongClickListener(null);

            binding.linear1.setFocusable(true);
            binding.linear1.setFocusableInTouchMode(false);
            binding.btnAppAction.setFocusable(true);
            binding.btnAppAction.setFocusableInTouchMode(false);
            binding.linear1.setNextFocusRightId(binding.btnAppAction.getId());
            binding.btnAppAction.setNextFocusLeftId(binding.linear1.getId());

            FocusHighlightUtil.apply(binding.linear1);
            FocusHighlightUtil.apply(binding.btnAppAction, 20, 2);

            if (selectionMode) {
                binding.linear1.setOnClickListener(v -> {
                    int pos = getAdapterPosition();
                    if (actionListener != null && pos != RecyclerView.NO_POSITION) {
                        AppModel current = items.get(pos);
                        if (!current.isProtected() && !current.isWhitelisted()) {

                            actionListener.onAppClick(current, pos);
                        }
                    }
                });
                binding.linear1.setOnLongClickListener(null);
                binding.linearOverflow.setOnClickListener(null);
            } else {
                // One tap opens the options; a second tap inside the short window
                // force-stops the app instead. The three-dot button opens the
                // options at once.
                binding.linear1.setOnClickListener(v -> {
                    int pos = getAdapterPosition();
                    if (actionListener == null || pos == RecyclerView.NO_POSITION) return;
                    long now = SystemClock.uptimeMillis();
                    AppModel tapped = items.get(pos);
                    boolean killable = !tapped.isProtected() && !tapped.isWhitelisted();
                    if (pendingSingleTap != null && now - lastTapAt <= DOUBLE_TAP_MS && killable) {
                        v.removeCallbacks(pendingSingleTap);
                        pendingSingleTap = null;
                        v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                        actionListener.onKillApp(tapped, pos);
                        return;
                    }
                    if (pendingSingleTap != null) {
                        v.removeCallbacks(pendingSingleTap);
                    }
                    lastTapAt = now;
                    pendingSingleTap = () -> {
                        pendingSingleTap = null;
                        int p = getAdapterPosition();
                        if (actionListener != null && p != RecyclerView.NO_POSITION) {
                            actionListener.onOverflowClick(items.get(p), v);
                        }
                    };
                    v.postDelayed(pendingSingleTap, DOUBLE_TAP_MS);
                });
                binding.linearOverflow.setVisibility(View.VISIBLE);
                binding.linearOverflow.setOnClickListener(v -> {
                    int p = getAdapterPosition();
                    if (actionListener != null && p != RecyclerView.NO_POSITION) {
                        actionListener.onOverflowClick(items.get(p), v);
                    }
                });
                binding.linear1.setOnLongClickListener(v -> {
                    int pos = getAdapterPosition();
                    if (actionListener != null && pos != RecyclerView.NO_POSITION) {
                        AppModel current = items.get(pos);
                        if (!current.isProtected() && !current.isWhitelisted()) {

                            actionListener.onAppClick(current, pos);
                            return true;
                        }
                    }
                    return false;
                });
            }

            float alpha;
            if (app.isProtected()) {
                alpha = 0.4f;
            } else if (app.isWhitelisted()) {
                alpha = 0.85f;
            } else {
                alpha = 1.0f;
            }
            binding.appIcon.setAlpha(alpha);
            binding.appName.setAlpha(alpha);
            binding.appPkg.setAlpha(alpha);
            binding.appRam.setAlpha(alpha);
            binding.appCpu.setAlpha(alpha);
            binding.badgeSystem.setAlpha(alpha);
            binding.badgePersistent.setAlpha(alpha);
            binding.badgePolicy.setAlpha(alpha);

            if (app.isProtected()) {
                binding.btnAppAction.setVisibility(View.GONE);
                binding.btnAppAction.setClickable(false);
                binding.btnAppAction.setOnClickListener(null);

            } else if (app.isWhitelisted()) {
                binding.btnAppAction.setAlpha(alpha);
                binding.btnAppAction.setVisibility(View.GONE);
                binding.btnAppAction.setClickable(false);
                binding.btnAppAction.setOnClickListener(null);

            } else if (selectionMode) {
                binding.btnAppAction.setAlpha(1.0f);
                binding.btnAppAction.setVisibility(View.VISIBLE);
                binding.btnAppAction.setClickable(true);
                binding.btnAppAction.setImageResource(
                        app.isSelected()
                                ? R.drawable.ic_checkbox_checked
                                : R.drawable.ic_checkbox_unchecked);
                binding.btnAppAction.setContentDescription(context.getString(
                        app.isSelected() ? R.string.a11y_deselect_app : R.string.a11y_select_app));
                binding.btnAppAction.setOnClickListener(v -> {
                    int pos = getAdapterPosition();
                    if (actionListener != null && pos != RecyclerView.NO_POSITION) {
                        actionListener.onAppClick(items.get(pos), pos);
                    }
                });

            } else {
                binding.btnAppAction.setAlpha(1.0f);
                binding.btnAppAction.setImageResource(R.drawable.ic_force_stop);
                binding.btnAppAction.setContentDescription(context.getString(R.string.a11y_force_stop_app));
                binding.btnAppAction.setVisibility(View.VISIBLE);
                binding.btnAppAction.setClickable(true);
                binding.btnAppAction.setOnClickListener(v -> {
                    int pos = getAdapterPosition();
                    if (actionListener != null && pos != RecyclerView.NO_POSITION) {

                        actionListener.onKillApp(items.get(pos), pos);
                    }
                });
            }
        }

        private void bindPolicyBadge(AppModel app) {
            int textRes;
            switch (app.getPolicyListStatus()) {
                case AppPolicyListState.STATUS_NEEDS_SETUP:
                    textRes = R.string.policy_badge_needs_setup;
                    break;
                case AppPolicyListState.STATUS_SMART:
                    textRes = R.string.policy_badge_managed_smart;
                    break;
                case AppPolicyListState.STATUS_IMMEDIATE:
                    textRes = R.string.policy_badge_managed_immediate;
                    break;
                case AppPolicyListState.STATUS_PROTECTED:
                case AppPolicyListState.STATUS_UNMANAGED:
                default:
                    binding.badgePolicy.setVisibility(View.GONE);
                    binding.badgePolicy.setText("");
                    binding.badgePolicy.setContentDescription(null);
                    return;
            }
            String text = context.getString(textRes);
            binding.badgePolicy.setText(text);
            binding.badgePolicy.setContentDescription(text);
            binding.badgePolicy.setVisibility(View.VISIBLE);
        }
    }
}