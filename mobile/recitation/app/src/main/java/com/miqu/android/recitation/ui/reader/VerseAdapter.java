package com.miqu.android.recitation.ui.reader;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.color.MaterialColors;
import com.miqu.android.recitation.R;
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
        holder.bind(verses.get(position));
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

        public void bind(Verse verse) {
            boolean isCurrentPlaying = playingVerseNumber != null && verse.verseNumber == playingVerseNumber;

            int primaryColor = MaterialColors.getColor(
                    binding.getRoot(), androidx.appcompat.R.attr.colorPrimary);
            int defaultStrokeColor = MaterialColors.getColor(
                    binding.getRoot(), com.google.android.material.R.attr.colorOutlineVariant);
            int defaultBgColor = MaterialColors.getColor(
                    binding.getRoot(), com.google.android.material.R.attr.colorSurfaceContainerLow);
            int activeBgColor = MaterialColors.getColor(
                    binding.getRoot(), com.google.android.material.R.attr.colorSurfaceContainerHigh);

            if (isCurrentPlaying) {
                binding.getRoot().setStrokeColor(primaryColor);
                binding.getRoot().setStrokeWidth(2);
                binding.getRoot().setCardBackgroundColor(activeBgColor);
            } else {
                binding.getRoot().setStrokeColor(defaultStrokeColor);
                binding.getRoot().setStrokeWidth(1);
                binding.getRoot().setCardBackgroundColor(defaultBgColor);
            }

            binding.textVerseKey.setText(verse.surahNumber + ":" + verse.verseNumber);

            boolean showArabic = forceShowArabic || userSettings.isShowArabic();
            boolean showTranslation = forceShowTranslation || userSettings.isShowTranslation();

            binding.textArabic.setVisibility(showArabic ? View.VISIBLE : View.GONE);
            binding.textTranslation.setVisibility(showTranslation ? View.VISIBLE : View.GONE);
            binding.dividerVerse.setVisibility((showArabic && showTranslation) ? View.VISIBLE : View.GONE);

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

            if (isCurrentPlaying && isAudioPlaying) {
                binding.btnPlayVerse.setIconResource(R.drawable.ic_pause);
                binding.btnPlayVerse.setContentDescription(context.getString(R.string.nav_media));
            } else {
                binding.btnPlayVerse.setIconResource(R.drawable.ic_play_arrow);
                binding.btnPlayVerse.setContentDescription(context.getString(R.string.play));
            }

            binding.btnPlayVerse.setOnClickListener(v -> onPlayClick.onVerseAction(verse));

            binding.btnCopyVerse.setOnClickListener(v -> {
                ClipboardManager clipboard =
                        (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
                ClipData clip = ClipData.newPlainText(
                        "Ayah " + verse.surahNumber + ":" + verse.verseNumber,
                        verse.arabic + "\n\n" + translationText + "\n(" + verse.surahNumber + ":" + verse.verseNumber + ")"
                );
                clipboard.setPrimaryClip(clip);
                Toast.makeText(context, context.getString(R.string.verse_copied), Toast.LENGTH_SHORT).show();
            });

            binding.btnMorphology.setOnClickListener(v -> onMorphologyClick.onVerseAction(verse));
            binding.btnTafsir.setOnClickListener(v -> onTafsirClick.onVerseAction(verse));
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
