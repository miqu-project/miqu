package com.miqu.android.recitation.ui.reader;

import android.content.Context;
import android.graphics.Color;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.color.MaterialColors;
import com.miqu.android.recitation.data.UserSettings;
import com.miqu.android.recitation.databinding.ItemVerseBinding;
import com.miqu.android.recitation.model.Verse;
import com.miqu.android.recitation.util.FontHelper;

import java.util.Collections;
import java.util.List;

public class VerseAdapter extends RecyclerView.Adapter<VerseAdapter.VerseViewHolder> {

    public interface OnVerseActionListener {
        void onVerseAction(Verse verse);
    }

    private final Context context;
    private final UserSettings userSettings;
    public String overrideTranslation;
    public boolean forceShowTranslation;
    public boolean forceShowArabic;
    private final OnVerseActionListener onPlayClick;
    private final OnVerseActionListener onMorphologyClick;
    private final OnVerseActionListener onTafsirClick;
    private final OnVerseActionListener onMoreClick;

    private List<Verse> verses = Collections.emptyList();
    private Integer playingVerseNumber;
    private boolean isAudioPlaying = false;

    public VerseAdapter(
            Context context,
            UserSettings userSettings,
            String overrideTranslation,
            boolean forceShowTranslation,
            boolean forceShowArabic,
            OnVerseActionListener onPlayClick,
            OnVerseActionListener onMorphologyClick,
            OnVerseActionListener onTafsirClick,
            OnVerseActionListener onMoreClick) {
        this.context = context;
        this.userSettings = userSettings;
        this.overrideTranslation = overrideTranslation;
        this.forceShowTranslation = forceShowTranslation;
        this.forceShowArabic = forceShowArabic;
        this.onPlayClick = onPlayClick;
        this.onMorphologyClick = onMorphologyClick;
        this.onTafsirClick = onTafsirClick;
        this.onMoreClick = onMoreClick;
    }

    public void submitList(List<Verse> newList) {
        this.verses = newList != null ? newList : Collections.emptyList();
        notifyDataSetChanged();
    }

    private int findVerseIndex(int verseNumber) {
        for (int i = 0; i < verses.size(); i++) {
            if (verses.get(i).verseNumber == verseNumber) return i;
        }
        return -1;
    }

    public void setPlaybackState(Integer verseNumber, boolean isPlaying) {
        Integer oldVerse = playingVerseNumber;
        this.playingVerseNumber = verseNumber;
        this.isAudioPlaying = isPlaying;

        if (oldVerse != null) {
            int idx = findVerseIndex(oldVerse);
            if (idx != -1) notifyItemChanged(idx);
        }
        if (verseNumber != null) {
            int idx = findVerseIndex(verseNumber);
            if (idx != -1) notifyItemChanged(idx);
        }
    }

    @NonNull
    @Override
    public VerseViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ItemVerseBinding binding = ItemVerseBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false);
        return new VerseViewHolder(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull VerseViewHolder holder, int position) {
        holder.bind(verses.get(position), position == verses.size() - 1);
    }

    @Override
    public int getItemCount() {
        return verses.size();
    }

    public class VerseViewHolder extends RecyclerView.ViewHolder {
        private final ItemVerseBinding binding;

        public VerseViewHolder(ItemVerseBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        public void bind(Verse verse, boolean isLast) {
            boolean isCurrentPlaying = playingVerseNumber != null && verse.verseNumber == playingVerseNumber;

            if (isCurrentPlaying) {
                int activeBgColor = MaterialColors.getColor(
                        binding.getRoot(), com.google.android.material.R.attr.colorSurfaceContainerLow);
                binding.verseRoot.setBackgroundColor(activeBgColor);
            } else {
                binding.verseRoot.setBackgroundColor(Color.TRANSPARENT);
            }

            boolean showArabic = forceShowArabic || userSettings.isShowArabic();
            boolean showTranslation = forceShowTranslation || userSettings.isShowTranslation();

            binding.textArabic.setVisibility(showArabic ? View.VISIBLE : View.GONE);
            binding.textTranslation.setVisibility(showTranslation ? View.VISIBLE : View.GONE);
            binding.dividerVerse.setVisibility(isLast ? View.GONE : View.VISIBLE);

            if (showArabic) {
                binding.textArabic.setText(verse.arabic);
                binding.textArabic.setTextSize(userSettings.getArabicFontSize());
                binding.textArabic.setTypeface(FontHelper.getArabicTypeface(context));
                binding.textArabic.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_END);
                binding.textArabic.setGravity(Gravity.END | Gravity.RIGHT);
            }

            String activeTranslation = overrideTranslation != null
                    ? overrideTranslation
                    : userSettings.getTranslation();
            String translationText = verse.getTranslation(activeTranslation);
            if (showTranslation) {
                binding.textTranslation.setText(translationText);
                binding.textTranslation.setTextSize(userSettings.getTranslationFontSize());
                binding.textTranslation.setTypeface(
                        FontHelper.getTranslationTypeface(context, activeTranslation, userSettings));
            }

            binding.btnMoreActions.setOnClickListener(v -> {
                if (onMoreClick != null) onMoreClick.onVerseAction(verse);
            });
            binding.getRoot().setOnLongClickListener(v -> {
                if (onMoreClick != null) {
                    onMoreClick.onVerseAction(verse);
                    return true;
                }
                return false;
            });
        }
    }
}
