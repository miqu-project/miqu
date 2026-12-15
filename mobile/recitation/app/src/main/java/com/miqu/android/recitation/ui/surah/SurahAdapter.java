package com.miqu.android.recitation.ui.surah;

import android.content.res.ColorStateList;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.core.graphics.ColorUtils;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.color.MaterialColors;
import com.miqu.android.recitation.databinding.ItemSurahBinding;
import com.miqu.android.recitation.model.Surah;
import com.miqu.android.recitation.util.FontHelper;

import java.util.Collections;
import java.util.List;

public class SurahAdapter extends RecyclerView.Adapter<SurahAdapter.SurahViewHolder> {

    public interface OnSurahClickListener {
        void onSurahClick(Surah surah);
    }

    public interface OnSurahLongClickListener {
        void onSurahLongClick(Surah surah);
    }

    private final OnSurahClickListener onSurahClick;
    private final OnSurahLongClickListener onSurahLongClick;
    private List<Surah> surahs = Collections.emptyList();

    public SurahAdapter(OnSurahClickListener onSurahClick) {
        this(onSurahClick, null);
    }

    public SurahAdapter(OnSurahClickListener onSurahClick, OnSurahLongClickListener onSurahLongClick) {
        this.onSurahClick = onSurahClick;
        this.onSurahLongClick = onSurahLongClick;
    }

    public void submitList(List<Surah> newList) {
        this.surahs = newList != null ? newList : Collections.emptyList();
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public SurahViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ItemSurahBinding binding = ItemSurahBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false);
        return new SurahViewHolder(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull SurahViewHolder holder, int position) {
        holder.bind(surahs.get(position));
    }

    @Override
    public int getItemCount() {
        return surahs.size();
    }

    public class SurahViewHolder extends RecyclerView.ViewHolder {
        private final ItemSurahBinding binding;

        public SurahViewHolder(ItemSurahBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        public void bind(Surah surah) {
            bindSurahItem(binding, surah);

            binding.getRoot().setOnClickListener(v -> onSurahClick.onSurahClick(surah));
            binding.getRoot().setOnLongClickListener(v -> {
                if (onSurahLongClick != null) {
                    onSurahLongClick.onSurahLongClick(surah);
                    return true;
                }
                return false;
            });
        }
    }

    public static void bindSurahItem(@NonNull ItemSurahBinding binding, @NonNull Surah surah) {
        int primaryColor = MaterialColors.getColor(
                binding.getRoot(), androidx.appcompat.R.attr.colorPrimary);
        int tertiaryColor = MaterialColors.getColor(
                binding.getRoot(), com.google.android.material.R.attr.colorTertiary, primaryColor);

        String numberPrefix = surah.id + ".";
        String fullTitle = numberPrefix + " " + surah.transliteration;
        SpannableString titleSpan = new SpannableString(fullTitle);
        titleSpan.setSpan(new ForegroundColorSpan(primaryColor),
                0, numberPrefix.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        titleSpan.setSpan(new RelativeSizeSpan(0.90f),
                0, numberPrefix.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        binding.textSurahTransliteration.setText(titleSpan);

        boolean isMedinan = "medinan".equalsIgnoreCase(surah.type);
        int accentBase = isMedinan ? tertiaryColor : primaryColor;
        int accentAlpha = isMedinan ? 102 : 89;
        binding.viewSurahAccent.setBackgroundTintList(
                ColorStateList.valueOf(ColorUtils.setAlphaComponent(accentBase, accentAlpha)));

        String typeStr = surah.type.isEmpty()
                ? ""
                : Character.toUpperCase(surah.type.charAt(0)) + surah.type.substring(1);
        binding.textSurahMeta.setText(typeStr + " • " + surah.totalVerses + " Verses");
        binding.textSurahMeaning.setText(surah.english);
        binding.textSurahArabic.setText(surah.name);
        binding.textSurahArabic.setTypeface(
                FontHelper.getArabicTypeface(binding.getRoot().getContext()));
    }
}
