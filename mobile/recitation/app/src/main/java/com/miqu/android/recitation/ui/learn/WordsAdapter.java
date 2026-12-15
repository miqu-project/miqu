package com.miqu.android.recitation.ui.learn;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.color.MaterialColors;
import com.miqu.android.recitation.databinding.ItemQuranWordBinding;
import com.miqu.android.recitation.model.QuranWord;
import com.miqu.android.recitation.util.FontHelper;

import java.text.NumberFormat;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public class WordsAdapter extends RecyclerView.Adapter<WordsAdapter.WordViewHolder> {

    public interface OnWordClickListener {
        void onWordClick(QuranWord word);
    }

    private final OnWordClickListener onWordClick;
    private List<QuranWord> words = Collections.emptyList();

    public WordsAdapter(OnWordClickListener onWordClick) {
        this.onWordClick = onWordClick;
    }

    public void submitList(List<QuranWord> newList) {
        this.words = newList != null ? newList : Collections.emptyList();
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public WordViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ItemQuranWordBinding binding = ItemQuranWordBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false);
        return new WordViewHolder(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull WordViewHolder holder, int position) {
        holder.bind(words.get(position));
    }

    @Override
    public int getItemCount() {
        return words.size();
    }

    public class WordViewHolder extends RecyclerView.ViewHolder {
        private final ItemQuranWordBinding binding;

        public WordViewHolder(ItemQuranWordBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        public void bind(QuranWord word) {
            Context context = binding.getRoot().getContext();
            boolean isNight = (context.getResources().getConfiguration().uiMode
                    & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;

            binding.textWordArabic.setText(word.arabic);
            binding.textWordArabic.setTypeface(FontHelper.getArabicTypeface(context));

            String english = word.english != null ? word.english.trim() : "";
            if (!english.isEmpty()) {
                binding.textWordEnglish.setVisibility(View.VISIBLE);
                binding.textWordEnglish.setText(english);
            } else {
                binding.textWordEnglish.setVisibility(View.GONE);
            }

            // Frequency pill (soft coral/amber tonal pill)
            String formattedCount = NumberFormat.getIntegerInstance(Locale.US).format(word.count);
            binding.textWordCount.setText(
                    formattedCount + (word.count == 1 ? " occurrence" : " occurrences"));
            applyPillStyle(
                    context,
                    binding.textWordCount,
                    Color.parseColor(isNight ? "#3D231A" : "#FCE8DF"),
                    Color.parseColor(isNight ? "#F2A78E" : "#9A3B1E"));

            // Root pill (soft emerald tonal pill)
            if (word.root != null && !word.root.trim().isEmpty()) {
                binding.textWordRootBadge.setVisibility(View.VISIBLE);
                binding.textWordRootBadge.setText("Root: " + word.root.trim());
                applyPillStyle(
                        context,
                        binding.textWordRootBadge,
                        Color.parseColor(isNight ? "#1A3A2E" : "#DFF2E8"),
                        Color.parseColor(isNight ? "#8ED6B5" : "#1B5E3F"));
            } else {
                binding.textWordRootBadge.setVisibility(View.GONE);
            }

            // Circular tonal chevron button
            int chevronBgColor = MaterialColors.getColor(
                    binding.getRoot(), com.google.android.material.R.attr.colorSurfaceContainerHigh);
            GradientDrawable chevronBg = new GradientDrawable();
            chevronBg.setShape(GradientDrawable.OVAL);
            chevronBg.setColor(chevronBgColor);
            binding.iconWordChevron.setBackground(chevronBg);

            binding.getRoot().setOnClickListener(v -> onWordClick.onWordClick(word));
        }

        private void applyPillStyle(Context context, View view, @ColorInt int bgColor, @ColorInt int textColor) {
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(bgColor);
            bg.setCornerRadius(TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_DIP, 100, context.getResources().getDisplayMetrics()));
            view.setBackground(bg);
            if (view instanceof android.widget.TextView) {
                ((android.widget.TextView) view).setTextColor(textColor);
            }
        }
    }
}
