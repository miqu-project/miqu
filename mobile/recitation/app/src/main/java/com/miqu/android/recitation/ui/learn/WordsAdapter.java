package com.miqu.android.recitation.ui.learn;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.button.MaterialButton;
import com.miqu.android.recitation.databinding.ItemQuranWordBinding;
import com.miqu.android.recitation.model.QuranWord;
import com.miqu.android.recitation.util.FontHelper;

import java.text.NumberFormat;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public class WordsAdapter extends RecyclerView.Adapter<WordsAdapter.WordViewHolder> {

    public interface OnWordActionListener {
        void onOccurrencesClick(QuranWord word);
        void onRootClick(String root);
    }

    private final OnWordActionListener listener;
    private List<QuranWord> words = Collections.emptyList();

    public WordsAdapter(OnWordActionListener listener) {
        this.listener = listener;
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

            // Occurrences button (soft coral/amber tonal pill)
            String formattedCount = NumberFormat.getIntegerInstance(Locale.US).format(word.count);
            binding.btnWordOccurrences.setText(
                    formattedCount + (word.count == 1 ? " exact match" : " exact matches"));
            applyPillStyle(
                    binding.btnWordOccurrences,
                    Color.parseColor(isNight ? "#3D231A" : "#FCE8DF"),
                    Color.parseColor(isNight ? "#F2A78E" : "#9A3B1E"));
            binding.btnWordOccurrences.setOnClickListener(v -> listener.onOccurrencesClick(word));

            // Root button (soft emerald tonal pill)
            String root = word.root != null ? word.root.trim() : "";
            if (!root.isEmpty()) {
                binding.btnWordRoot.setVisibility(View.VISIBLE);
                binding.btnWordRoot.setText("Root: " + root);
                applyPillStyle(
                        binding.btnWordRoot,
                        Color.parseColor(isNight ? "#1A3A2E" : "#DFF2E8"),
                        Color.parseColor(isNight ? "#8ED6B5" : "#1B5E3F"));
                binding.btnWordRoot.setOnClickListener(v -> listener.onRootClick(root));
            } else {
                binding.btnWordRoot.setVisibility(View.GONE);
                binding.btnWordRoot.setOnClickListener(null);
            }
        }

        private void applyPillStyle(MaterialButton button, @ColorInt int bgColor, @ColorInt int textColor) {
            button.setBackgroundTintList(ColorStateList.valueOf(bgColor));
            button.setTextColor(textColor);
        }
    }
}
