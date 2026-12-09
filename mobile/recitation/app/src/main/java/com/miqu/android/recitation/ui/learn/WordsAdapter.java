package com.miqu.android.recitation.ui.learn;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.miqu.android.recitation.databinding.ItemQuranWordBinding;
import com.miqu.android.recitation.model.QuranWord;
import com.miqu.android.recitation.util.FontHelper;

import java.util.Collections;
import java.util.List;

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
            binding.textWordArabic.setText(word.arabic);
            binding.textWordArabic.setTypeface(
                    FontHelper.getArabicTypeface(binding.getRoot().getContext()));

            binding.textWordCount.setText(word.count + "x");

            if (!word.root.trim().isEmpty()) {
                binding.textWordRootBadge.setVisibility(View.VISIBLE);
                binding.textWordRootBadge.setText("Root: " + word.root);
            } else {
                binding.textWordRootBadge.setVisibility(View.GONE);
            }

            binding.getRoot().setOnClickListener(v -> onWordClick.onWordClick(word));
        }
    }
}
