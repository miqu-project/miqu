package com.miqu.android.recitation.ui.settings;

import android.content.Context;
import android.graphics.Color;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.color.MaterialColors;
import com.miqu.android.recitation.databinding.DialogSettingsPickerBinding;
import com.miqu.android.recitation.databinding.ItemSettingsPickerBinding;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Reusable Material 3 BottomSheet option picker with optional search, rich subtitles, and live updates.
 */
public final class SettingsPickerHelper {

    public static final class PickerItem {
        final String title;
        @Nullable
        final String subtitle;
        @Nullable
        final String badge;
        final boolean highlightBadgePrimary;

        public PickerItem(
                @NonNull String title,
                @Nullable String subtitle,
                @Nullable String badge,
                boolean highlightBadgePrimary) {
            this.title = title;
            this.subtitle = subtitle;
            this.badge = badge;
            this.highlightBadgePrimary = highlightBadgePrimary;
        }
    }

    public interface OnOptionSelected {
        void onSelected(int originalIndex);
    }

    public interface DynamicPickerController {
        boolean isShowing();
        void updateOptions(@NonNull List<PickerItem> newOptions, int newSelectedIndex);
        void hideSyncStatus();
    }

    private SettingsPickerHelper() {}

    public static void showPickerSheet(
            @NonNull Context context,
            @NonNull LayoutInflater inflater,
            @NonNull String title,
            @NonNull List<PickerItem> options,
            int selectedIndex,
            @NonNull OnOptionSelected listener) {
        showDynamicPickerSheet(context, inflater, title, options, selectedIndex, null, false, listener);
    }

    static DynamicPickerController showDynamicPickerSheet(
            @NonNull Context context,
            @NonNull LayoutInflater inflater,
            @NonNull String title,
            @NonNull List<PickerItem> initialOptions,
            int initialSelectedIndex,
            @Nullable String syncMessage,
            boolean enableSearch,
            @NonNull OnOptionSelected listener) {

        BottomSheetDialog dialog = new BottomSheetDialog(context);
        DialogSettingsPickerBinding sheetBinding = DialogSettingsPickerBinding.inflate(inflater);
        dialog.setContentView(sheetBinding.getRoot());

        Window window = dialog.getWindow();
        if (window != null) {
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }

        sheetBinding.textPickerTitle.setText(title);
        if (syncMessage != null) {
            sheetBinding.layoutPickerSyncStatus.setVisibility(View.VISIBLE);
            sheetBinding.textPickerSyncStatus.setText(syncMessage);
        } else {
            sheetBinding.layoutPickerSyncStatus.setVisibility(View.GONE);
        }

        final List<PickerItem> fullList = new ArrayList<>(initialOptions);
        final List<Integer> filteredIndices = new ArrayList<>();
        final int[] selectedOriginalIndex = {initialSelectedIndex};
        final String[] currentQuery = {""};

        RecyclerView.Adapter<PickerViewHolder> adapter = new RecyclerView.Adapter<PickerViewHolder>() {
            @NonNull
            @Override
            public PickerViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
                ItemSettingsPickerBinding itemBinding = ItemSettingsPickerBinding.inflate(
                        LayoutInflater.from(parent.getContext()), parent, false);
                return new PickerViewHolder(itemBinding);
            }

            @Override
            public void onBindViewHolder(@NonNull PickerViewHolder holder, int position) {
                int originalIdx = filteredIndices.get(position);
                PickerItem item = fullList.get(originalIdx);
                boolean isSelected = originalIdx == selectedOriginalIndex[0];

                ItemSettingsPickerBinding b = holder.itemBinding;
                b.textOptionLabel.setText(item.title);
                b.iconOptionSelected.setVisibility(isSelected ? View.VISIBLE : View.GONE);

                if (item.subtitle != null && !item.subtitle.isEmpty()) {
                    b.textOptionSubtitle.setVisibility(View.VISIBLE);
                    b.textOptionSubtitle.setText(item.subtitle);
                } else {
                    b.textOptionSubtitle.setVisibility(View.GONE);
                }

                if (item.badge != null && !item.badge.isEmpty()) {
                    b.cardOptionBadge.setVisibility(View.VISIBLE);
                    b.textOptionBadge.setText(item.badge);
                    int badgeBg = item.highlightBadgePrimary
                            ? MaterialColors.getColor(holder.itemView, com.google.android.material.R.attr.colorTertiaryContainer)
                            : MaterialColors.getColor(holder.itemView, com.google.android.material.R.attr.colorSecondaryContainer);
                    int badgeFg = item.highlightBadgePrimary
                            ? MaterialColors.getColor(holder.itemView, com.google.android.material.R.attr.colorOnTertiaryContainer)
                            : MaterialColors.getColor(holder.itemView, com.google.android.material.R.attr.colorOnSecondaryContainer);
                    b.cardOptionBadge.setCardBackgroundColor(badgeBg);
                    b.textOptionBadge.setTextColor(badgeFg);
                } else {
                    b.cardOptionBadge.setVisibility(View.GONE);
                }

                int bgColor = isSelected
                        ? MaterialColors.getColor(holder.itemView, com.google.android.material.R.attr.colorPrimaryContainer)
                        : Color.TRANSPARENT;
                int titleColor = isSelected
                        ? MaterialColors.getColor(holder.itemView, com.google.android.material.R.attr.colorOnPrimaryContainer)
                        : MaterialColors.getColor(holder.itemView, com.google.android.material.R.attr.colorOnSurface);
                int subColor = isSelected
                        ? MaterialColors.getColor(holder.itemView, com.google.android.material.R.attr.colorOnPrimaryContainer)
                        : MaterialColors.getColor(holder.itemView, com.google.android.material.R.attr.colorOnSurfaceVariant);

                b.cardOption.setCardBackgroundColor(bgColor);
                b.textOptionLabel.setTextColor(titleColor);
                b.textOptionSubtitle.setTextColor(subColor);
                b.cardOption.setOnClickListener(v -> {
                    dialog.dismiss();
                    listener.onSelected(originalIdx);
                });
            }

            @Override
            public int getItemCount() {
                return filteredIndices.size();
            }
        };

        Runnable applyFilter = () -> {
            filteredIndices.clear();
            String q = currentQuery[0].trim().toLowerCase(Locale.ROOT);
            for (int i = 0; i < fullList.size(); i++) {
                PickerItem item = fullList.get(i);
                if (q.isEmpty()
                        || item.title.toLowerCase(Locale.ROOT).contains(q)
                        || (item.subtitle != null && item.subtitle.toLowerCase(Locale.ROOT).contains(q))) {
                    filteredIndices.add(i);
                }
            }
            sheetBinding.textPickerEmpty.setVisibility(
                    filteredIndices.isEmpty() ? View.VISIBLE : View.GONE);
            adapter.notifyDataSetChanged();
        };

        final boolean[] searchWired = {false};
        Runnable ensureSearchVisibleIfNeeded = () -> {
            boolean showSearch = enableSearch || fullList.size() > 7;
            if (!showSearch) return;
            sheetBinding.inputLayoutPickerSearch.setVisibility(View.VISIBLE);
            if (searchWired[0]) return;
            searchWired[0] = true;
            sheetBinding.editPickerSearch.addTextChangedListener(new TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

                @Override
                public void onTextChanged(CharSequence s, int start, int before, int count) {
                    currentQuery[0] = s != null ? s.toString() : "";
                    applyFilter.run();
                }

                @Override
                public void afterTextChanged(Editable s) {}
            });
            sheetBinding.editPickerSearch.setOnFocusChangeListener((v, hasFocus) -> {
                if (hasFocus) {
                    expandBottomSheet(dialog);
                }
            });
        };

        applyFilter.run();
        sheetBinding.recyclerPickerOptions.setAdapter(adapter);
        ensureSearchVisibleIfNeeded.run();

        dialog.setOnShowListener(d -> {
            ensureSearchVisibleIfNeeded.run();
            int visibleIdx = filteredIndices.indexOf(selectedOriginalIndex[0]);
            if (visibleIdx > 2 && sheetBinding.recyclerPickerOptions.getLayoutManager() instanceof LinearLayoutManager) {
                ((LinearLayoutManager) sheetBinding.recyclerPickerOptions.getLayoutManager())
                        .scrollToPositionWithOffset(visibleIdx, 80);
            }
        });

        dialog.show();

        return new DynamicPickerController() {
            @Override
            public boolean isShowing() {
                return dialog.isShowing();
            }

            @Override
            public void updateOptions(@NonNull List<PickerItem> newOptions, int newSelectedIndex) {
                fullList.clear();
                fullList.addAll(newOptions);
                selectedOriginalIndex[0] = newSelectedIndex;
                ensureSearchVisibleIfNeeded.run();
                applyFilter.run();
            }

            @Override
            public void hideSyncStatus() {
                sheetBinding.layoutPickerSyncStatus.setVisibility(View.GONE);
            }
        };
    }

    private static void expandBottomSheet(@NonNull BottomSheetDialog dialog) {
        FrameLayout bottomSheet = dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
        if (bottomSheet != null) {
            BottomSheetBehavior<FrameLayout> behavior = BottomSheetBehavior.from(bottomSheet);
            behavior.setSkipCollapsed(true);
            behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
        }
    }

    private static class PickerViewHolder extends RecyclerView.ViewHolder {
        final ItemSettingsPickerBinding itemBinding;

        PickerViewHolder(ItemSettingsPickerBinding itemBinding) {
            super(itemBinding.getRoot());
            this.itemBinding = itemBinding;
        }
    }
}
