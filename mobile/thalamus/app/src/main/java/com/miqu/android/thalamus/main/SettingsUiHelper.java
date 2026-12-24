package com.miqu.android.thalamus.main;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.widget.NestedScrollView;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.divider.MaterialDivider;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.miqu.android.thalamus.R;

/**
 * Programmatic Material 3 UI builders for Search settings screens.
 */
final class SettingsUiHelper {

    private SettingsUiHelper() {
    }

    static int dp(@NonNull Context context, float dp) {
        return Math.round(dp * context.getResources().getDisplayMetrics().density);
    }

    static int attrColor(@NonNull View view, int attr) {
        return MaterialColors.getColor(view, attr);
    }

    static NestedScrollView createRootScroll(@NonNull Context context, @NonNull LinearLayout outColumn) {
        NestedScrollView scroll = new NestedScrollView(context);
        scroll.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        scroll.setClipToPadding(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        int hPad = dp(context, 16);
        scroll.setPadding(hPad, dp(context, 8), hPad, dp(context, 40));

        outColumn.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        outColumn.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(outColumn);
        return scroll;
    }

    static TextView addSectionHeader(@NonNull LinearLayout parent, @NonNull String title, boolean isFirst) {
        Context ctx = parent.getContext();
        TextView tv = new TextView(ctx);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMarginStart(dp(ctx, 8));
        lp.topMargin = isFirst ? 0 : dp(ctx, 4);
        lp.bottomMargin = dp(ctx, 8);
        tv.setLayoutParams(lp);
        tv.setText(title);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        tv.setLetterSpacing(0.03f);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tv.setTextColor(attrColor(parent, androidx.appcompat.R.attr.colorPrimary));
        parent.addView(tv);
        return tv;
    }

    static LinearLayout addCardGroup(@NonNull LinearLayout parent) {
        Context ctx = parent.getContext();
        MaterialCardView card = new MaterialCardView(ctx);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(ctx, 20);
        card.setLayoutParams(lp);
        card.setRadius(dp(ctx, 24));
        card.setCardElevation(0f);
        card.setStrokeWidth(0);
        card.setCardBackgroundColor(attrColor(parent, com.google.android.material.R.attr.colorSurfaceContainerLow));

        LinearLayout inner = new LinearLayout(ctx);
        inner.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        inner.setOrientation(LinearLayout.VERTICAL);
        card.addView(inner);
        parent.addView(card);
        return inner;
    }

    static void addDivider(@NonNull LinearLayout cardInner, boolean withIconIndent) {
        Context ctx = cardInner.getContext();
        MaterialDivider divider = new MaterialDivider(ctx);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMarginStart(dp(ctx, withIconIndent ? 72 : 20));
        lp.setMarginEnd(dp(ctx, 16));
        divider.setLayoutParams(lp);
        divider.setDividerThickness(dp(ctx, 1));
        divider.setDividerColor(attrColor(cardInner, com.google.android.material.R.attr.colorOutlineVariant));
        cardInner.addView(divider);
    }

    static HeroCard addHeroCard(
            @NonNull LinearLayout parent,
            @DrawableRes int iconRes,
            @NonNull String title,
            @NonNull String summary) {
        Context ctx = parent.getContext();
        MaterialCardView card = new MaterialCardView(ctx);
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.bottomMargin = dp(ctx, 20);
        card.setLayoutParams(cardLp);
        card.setRadius(dp(ctx, 24));
        card.setCardElevation(0f);
        card.setStrokeWidth(0);
        card.setCardBackgroundColor(attrColor(parent, com.google.android.material.R.attr.colorSurfaceContainerLow));

        LinearLayout row = new LinearLayout(ctx);
        row.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.TOP);
        int pad = dp(ctx, 18);
        row.setPadding(pad, pad, pad, pad);

        MaterialCardView badge = createIconBadge(ctx, iconRes, 44, 22);
        row.addView(badge);
        ImageView badgeIcon = (ImageView) badge.getChildAt(0);

        LinearLayout textCol = new LinearLayout(ctx);
        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f);
        textLp.setMarginStart(dp(ctx, 16));
        textCol.setLayoutParams(textLp);
        textCol.setOrientation(LinearLayout.VERTICAL);

        TextView titleView = new TextView(ctx);
        titleView.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleMedium);
        titleView.setTextColor(attrColor(parent, com.google.android.material.R.attr.colorOnSurface));
        titleView.setText(title);
        textCol.addView(titleView);

        TextView summaryView = new TextView(ctx);
        LinearLayout.LayoutParams sumLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        sumLp.topMargin = dp(ctx, 4);
        summaryView.setLayoutParams(sumLp);
        summaryView.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
        summaryView.setTextColor(attrColor(parent, com.google.android.material.R.attr.colorOnSurfaceVariant));
        summaryView.setText(summary);
        textCol.addView(summaryView);

        row.addView(textCol);
        card.addView(row);
        parent.addView(card);
        return new HeroCard(card, badge, badgeIcon, titleView, summaryView);
    }

    static RowHolder addRow(
            @NonNull LinearLayout cardInner,
            @DrawableRes int iconRes,
            @NonNull String title,
            @Nullable String summary,
            @DrawableRes int trailingRes,
            @Nullable View.OnClickListener onClick) {
        Context ctx = cardInner.getContext();
        LinearLayout row = new LinearLayout(ctx);
        row.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(ctx, 68));
        row.setPadding(dp(ctx, 16), dp(ctx, 12), dp(ctx, 16), dp(ctx, 12));

        if (onClick != null) {
            TypedValue tv = new TypedValue();
            ctx.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true);
            row.setBackgroundResource(tv.resourceId);
            row.setClickable(true);
            row.setFocusable(true);
            row.setOnClickListener(onClick);
        }

        MaterialCardView badge = null;
        ImageView badgeIcon = null;
        if (iconRes != 0) {
            badge = createIconBadge(ctx, iconRes, 40, 20);
            row.addView(badge);
            badgeIcon = (ImageView) badge.getChildAt(0);
        }

        LinearLayout textCol = new LinearLayout(ctx);
        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f);
        if (iconRes != 0) {
            textLp.setMarginStart(dp(ctx, 16));
        }
        textCol.setLayoutParams(textLp);
        textCol.setOrientation(LinearLayout.VERTICAL);

        TextView titleView = new TextView(ctx);
        titleView.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyLarge);
        titleView.setTextColor(attrColor(cardInner, com.google.android.material.R.attr.colorOnSurface));
        titleView.setText(title);
        textCol.addView(titleView);

        TextView summaryView = new TextView(ctx);
        LinearLayout.LayoutParams sumLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        sumLp.topMargin = dp(ctx, 2);
        summaryView.setLayoutParams(sumLp);
        summaryView.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
        summaryView.setTextColor(attrColor(cardInner, com.google.android.material.R.attr.colorOnSurfaceVariant));
        if (!TextUtils.isEmpty(summary)) {
            summaryView.setText(summary);
            summaryView.setVisibility(View.VISIBLE);
        } else {
            summaryView.setVisibility(View.GONE);
        }
        textCol.addView(summaryView);

        row.addView(textCol);

        ImageView trailingView = new ImageView(ctx);
        LinearLayout.LayoutParams trailLp = new LinearLayout.LayoutParams(dp(ctx, 20), dp(ctx, 20));
        trailLp.setMarginStart(dp(ctx, 12));
        trailingView.setLayoutParams(trailLp);
        if (trailingRes != 0) {
            trailingView.setImageResource(trailingRes);
            trailingView.setImageTintList(ColorStateList.valueOf(
                    attrColor(cardInner, com.google.android.material.R.attr.colorOnSurfaceVariant)));
            trailingView.setVisibility(View.VISIBLE);
        } else {
            trailingView.setVisibility(View.GONE);
        }
        row.addView(trailingView);

        cardInner.addView(row);
        return new RowHolder(row, badge, badgeIcon, titleView, summaryView, trailingView);
    }

    static SwitchHolder addSwitchRow(
            @NonNull LinearLayout cardInner,
            @DrawableRes int iconRes,
            @NonNull String title,
            @Nullable String summary,
            boolean initialChecked,
            @NonNull OnSwitchToggleListener listener) {
        Context ctx = cardInner.getContext();
        LinearLayout row = new LinearLayout(ctx);
        row.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(ctx, 68));
        row.setPadding(dp(ctx, 16), dp(ctx, 12), dp(ctx, 16), dp(ctx, 12));

        TypedValue tv = new TypedValue();
        ctx.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true);
        row.setBackgroundResource(tv.resourceId);
        row.setClickable(true);
        row.setFocusable(true);

        MaterialCardView badge = null;
        if (iconRes != 0) {
            badge = createIconBadge(ctx, iconRes, 40, 20);
            row.addView(badge);
        }

        LinearLayout textCol = new LinearLayout(ctx);
        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f);
        if (iconRes != 0) {
            textLp.setMarginStart(dp(ctx, 16));
        }
        textCol.setLayoutParams(textLp);
        textCol.setOrientation(LinearLayout.VERTICAL);

        TextView titleView = new TextView(ctx);
        titleView.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyLarge);
        titleView.setTextColor(attrColor(cardInner, com.google.android.material.R.attr.colorOnSurface));
        titleView.setText(title);
        textCol.addView(titleView);

        TextView summaryView = new TextView(ctx);
        LinearLayout.LayoutParams sumLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        sumLp.topMargin = dp(ctx, 2);
        summaryView.setLayoutParams(sumLp);
        summaryView.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
        summaryView.setTextColor(attrColor(cardInner, com.google.android.material.R.attr.colorOnSurfaceVariant));
        if (!TextUtils.isEmpty(summary)) {
            summaryView.setText(summary);
            summaryView.setVisibility(View.VISIBLE);
        } else {
            summaryView.setVisibility(View.GONE);
        }
        textCol.addView(summaryView);

        row.addView(textCol);

        MaterialSwitch materialSwitch = new MaterialSwitch(ctx);
        LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        swLp.setMarginStart(dp(ctx, 12));
        materialSwitch.setLayoutParams(swLp);
        materialSwitch.setChecked(initialChecked);
        materialSwitch.setClickable(false);
        materialSwitch.setFocusable(false);
        row.addView(materialSwitch);

        row.setOnClickListener(v -> {
            boolean target = !materialSwitch.isChecked();
            if (listener.onToggle(target)) {
                materialSwitch.setChecked(target);
            }
        });

        cardInner.addView(row);
        return new SwitchHolder(row, titleView, summaryView, materialSwitch);
    }

    static MaterialButtonToggleGroup addSegmentedControl(
            @NonNull LinearLayout cardInner,
            @DrawableRes int iconRes,
            @NonNull String title,
            @Nullable String summary,
            @NonNull String[] labels,
            @NonNull String[] values,
            @NonNull String currentValue,
            @NonNull OnSegmentSelectedListener listener) {
        Context ctx = cardInner.getContext();
        LinearLayout container = new LinearLayout(ctx);
        container.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        container.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(ctx, 16);
        container.setPadding(pad, pad, pad, pad);

        LinearLayout headerRow = new LinearLayout(ctx);
        headerRow.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);

        if (iconRes != 0) {
            headerRow.addView(createIconBadge(ctx, iconRes, 40, 20));
        }

        LinearLayout textCol = new LinearLayout(ctx);
        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f);
        if (iconRes != 0) {
            textLp.setMarginStart(dp(ctx, 16));
        }
        textCol.setLayoutParams(textLp);
        textCol.setOrientation(LinearLayout.VERTICAL);

        TextView titleView = new TextView(ctx);
        titleView.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyLarge);
        titleView.setTextColor(attrColor(cardInner, com.google.android.material.R.attr.colorOnSurface));
        titleView.setText(title);
        textCol.addView(titleView);

        if (!TextUtils.isEmpty(summary)) {
            TextView summaryView = new TextView(ctx);
            LinearLayout.LayoutParams sumLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            sumLp.topMargin = dp(ctx, 2);
            summaryView.setLayoutParams(sumLp);
            summaryView.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
            summaryView.setTextColor(attrColor(cardInner, com.google.android.material.R.attr.colorOnSurfaceVariant));
            summaryView.setText(summary);
            textCol.addView(summaryView);
        }

        headerRow.addView(textCol);
        container.addView(headerRow);

        MaterialButtonToggleGroup group = new MaterialButtonToggleGroup(ctx);
        LinearLayout.LayoutParams groupLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        groupLp.topMargin = dp(ctx, 14);
        group.setLayoutParams(groupLp);
        group.setSingleSelection(true);
        group.setSelectionRequired(true);

        int[] buttonIds = new int[labels.length];
        int checkedId = View.NO_ID;
        for (int i = 0; i < labels.length; i++) {
            MaterialButton btn = new MaterialButton(
                    ctx,
                    null,
                    com.google.android.material.R.attr.materialButtonOutlinedStyle);
            int id = View.generateViewId();
            buttonIds[i] = id;
            btn.setId(id);
            LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                    0,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    1f);
            btn.setLayoutParams(btnLp);
            btn.setText(labels[i]);
            btn.setSingleLine(true);
            btn.setEllipsize(TextUtils.TruncateAt.END);
            group.addView(btn);
            if (values[i].equals(currentValue)) {
                checkedId = id;
            }
        }
        if (checkedId != View.NO_ID) {
            group.check(checkedId);
        }
        group.addOnButtonCheckedListener((toggleGroup, id, isChecked) -> {
            if (!isChecked) {
                return;
            }
            for (int i = 0; i < buttonIds.length; i++) {
                if (buttonIds[i] == id) {
                    listener.onSelected(values[i], labels[i]);
                    break;
                }
            }
        });

        container.addView(group);
        cardInner.addView(container);
        return group;
    }

    static MaterialCardView createIconBadge(
            @NonNull Context ctx,
            @DrawableRes int iconRes,
            int sizeDp,
            int iconSizeDp) {
        MaterialCardView badge = new MaterialCardView(ctx);
        badge.setLayoutParams(new LinearLayout.LayoutParams(dp(ctx, sizeDp), dp(ctx, sizeDp)));
        badge.setRadius(dp(ctx, sizeDp / 2f));
        badge.setCardElevation(0f);
        badge.setStrokeWidth(0);
        badge.setCardBackgroundColor(MaterialColors.getColor(
                ctx, com.google.android.material.R.attr.colorSecondaryContainer, Color.LTGRAY));

        ImageView icon = new ImageView(ctx);
        MaterialCardView.LayoutParams iconLp = new MaterialCardView.LayoutParams(
                dp(ctx, iconSizeDp), dp(ctx, iconSizeDp));
        iconLp.gravity = Gravity.CENTER;
        icon.setLayoutParams(iconLp);
        icon.setImageResource(iconRes);
        icon.setImageTintList(ColorStateList.valueOf(MaterialColors.getColor(
                ctx, com.google.android.material.R.attr.colorOnSecondaryContainer, Color.BLACK)));
        badge.addView(icon);
        return badge;
    }

    static void showListPickerSheet(
            @NonNull Context context,
            @NonNull String title,
            @Nullable CharSequence[] entries,
            int selectedIndex,
            @NonNull OnListOptionSelected listener) {
        if (entries == null || entries.length == 0) {
            return;
        }
        BottomSheetDialog dialog = new BottomSheetDialog(context);
        View sheetView = LayoutInflater.from(context).inflate(R.layout.dialog_settings_picker, null);
        dialog.setContentView(sheetView);

        TextView titleView = sheetView.findViewById(R.id.textPickerTitle);
        titleView.setText(title);

        RecyclerView recyclerView = sheetView.findViewById(R.id.recyclerPickerOptions);
        recyclerView.setAdapter(new RecyclerView.Adapter<PickerOptionHolder>() {
            @NonNull
            @Override
            public PickerOptionHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
                View itemView = LayoutInflater.from(parent.getContext())
                        .inflate(R.layout.item_settings_picker, parent, false);
                return new PickerOptionHolder(itemView);
            }

            @Override
            public void onBindViewHolder(@NonNull PickerOptionHolder holder, int position) {
                boolean isSelected = position == selectedIndex;
                holder.label.setText(entries[position]);
                holder.checkIcon.setVisibility(isSelected ? View.VISIBLE : View.GONE);

                int bgColor = isSelected
                        ? MaterialColors.getColor(holder.itemView, com.google.android.material.R.attr.colorPrimaryContainer)
                        : Color.TRANSPARENT;
                int textColor = isSelected
                        ? MaterialColors.getColor(holder.itemView, com.google.android.material.R.attr.colorOnPrimaryContainer)
                        : MaterialColors.getColor(holder.itemView, com.google.android.material.R.attr.colorOnSurface);

                holder.card.setCardBackgroundColor(bgColor);
                holder.label.setTextColor(textColor);
                holder.card.setOnClickListener(v -> {
                    dialog.dismiss();
                    listener.onSelected(position);
                });
            }

            @Override
            public int getItemCount() {
                return entries.length;
            }
        });

        dialog.show();
    }

    static void showTextInputDialog(
            @NonNull Context context,
            @NonNull String title,
            @Nullable String message,
            @NonNull String hint,
            @Nullable String currentValue,
            @NonNull OnTextSubmitted listener) {
        View dialogView = LayoutInflater.from(context)
                .inflate(R.layout.dialog_edit_text_preference, null);
        TextInputLayout inputLayout = dialogView.findViewById(R.id.textInputLayout);
        TextInputEditText editText = dialogView.findViewById(R.id.editText);
        inputLayout.setHint(hint);
        if (currentValue != null) {
            editText.setText(currentValue);
            if (editText.getText() != null) {
                editText.setSelection(editText.getText().length());
            }
        }
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(context)
                .setTitle(title)
                .setView(dialogView)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                    String value = editText.getText() != null ? editText.getText().toString() : "";
                    listener.onSubmit(value);
                })
                .setNegativeButton(android.R.string.cancel, null);
        if (!TextUtils.isEmpty(message)) {
            builder.setMessage(message);
        }
        builder.show();
        editText.requestFocus();
    }

    interface OnSwitchToggleListener {
        boolean onToggle(boolean newValue);
    }

    interface OnSegmentSelectedListener {
        void onSelected(@NonNull String value, @NonNull String label);
    }

    interface OnListOptionSelected {
        void onSelected(int position);
    }

    interface OnTextSubmitted {
        void onSubmit(@NonNull String value);
    }

    static final class HeroCard {
        final MaterialCardView card;
        final MaterialCardView badge;
        final ImageView badgeIcon;
        final TextView title;
        final TextView summary;

        HeroCard(MaterialCardView card, MaterialCardView badge, ImageView badgeIcon, TextView title, TextView summary) {
            this.card = card;
            this.badge = badge;
            this.badgeIcon = badgeIcon;
            this.title = title;
            this.summary = summary;
        }

        void setHighlighted(boolean highlighted) {
            int cardBg = attrColor(card, highlighted
                    ? com.google.android.material.R.attr.colorPrimaryContainer
                    : com.google.android.material.R.attr.colorSurfaceContainerLow);
            int titleColor = attrColor(card, highlighted
                    ? com.google.android.material.R.attr.colorOnPrimaryContainer
                    : com.google.android.material.R.attr.colorOnSurface);
            int sumColor = attrColor(card, highlighted
                    ? com.google.android.material.R.attr.colorOnPrimaryContainer
                    : com.google.android.material.R.attr.colorOnSurfaceVariant);
            int badgeBg = attrColor(card, highlighted
                    ? androidx.appcompat.R.attr.colorPrimary
                    : com.google.android.material.R.attr.colorSecondaryContainer);
            int iconTint = attrColor(card, highlighted
                    ? com.google.android.material.R.attr.colorOnPrimary
                    : com.google.android.material.R.attr.colorOnSecondaryContainer);

            card.setCardBackgroundColor(cardBg);
            title.setTextColor(titleColor);
            summary.setTextColor(sumColor);
            badge.setCardBackgroundColor(badgeBg);
            badgeIcon.setImageTintList(ColorStateList.valueOf(iconTint));
        }
    }

    static final class RowHolder {
        final View root;
        @Nullable final MaterialCardView badge;
        @Nullable final ImageView badgeIcon;
        final TextView title;
        final TextView summary;
        final ImageView trailing;

        RowHolder(View root, @Nullable MaterialCardView badge, @Nullable ImageView badgeIcon,
                  TextView title, TextView summary, ImageView trailing) {
            this.root = root;
            this.badge = badge;
            this.badgeIcon = badgeIcon;
            this.title = title;
            this.summary = summary;
            this.trailing = trailing;
        }

        void setSummary(@Nullable String text) {
            if (TextUtils.isEmpty(text)) {
                summary.setVisibility(View.GONE);
            } else {
                summary.setText(text);
                summary.setVisibility(View.VISIBLE);
            }
        }

        void setStatusBadge(boolean granted) {
            trailing.setVisibility(View.VISIBLE);
            trailing.setImageResource(granted ? R.drawable.ic_check : R.drawable.ic_chevron_right);
            trailing.setImageTintList(ColorStateList.valueOf(attrColor(root, granted
                    ? androidx.appcompat.R.attr.colorPrimary
                    : com.google.android.material.R.attr.colorOnSurfaceVariant)));
            if (badge != null && badgeIcon != null) {
                badge.setCardBackgroundColor(attrColor(root, granted
                        ? com.google.android.material.R.attr.colorPrimaryContainer
                        : com.google.android.material.R.attr.colorSecondaryContainer));
                badgeIcon.setImageTintList(ColorStateList.valueOf(attrColor(root, granted
                        ? com.google.android.material.R.attr.colorOnPrimaryContainer
                        : com.google.android.material.R.attr.colorOnSecondaryContainer)));
            }
        }
    }

    static final class SwitchHolder {
        final View root;
        final TextView title;
        final TextView summary;
        final MaterialSwitch materialSwitch;

        SwitchHolder(View root, TextView title, TextView summary, MaterialSwitch materialSwitch) {
            this.root = root;
            this.title = title;
            this.summary = summary;
            this.materialSwitch = materialSwitch;
        }

        void setSummary(@Nullable String text) {
            if (TextUtils.isEmpty(text)) {
                summary.setVisibility(View.GONE);
            } else {
                summary.setText(text);
                summary.setVisibility(View.VISIBLE);
            }
        }
    }

    private static final class PickerOptionHolder extends RecyclerView.ViewHolder {
        final MaterialCardView card;
        final TextView label;
        final ImageView checkIcon;

        PickerOptionHolder(@NonNull View itemView) {
            super(itemView);
            card = itemView.findViewById(R.id.cardOption);
            label = itemView.findViewById(R.id.textOptionLabel);
            checkIcon = itemView.findViewById(R.id.iconOptionSelected);
        }
    }
}
