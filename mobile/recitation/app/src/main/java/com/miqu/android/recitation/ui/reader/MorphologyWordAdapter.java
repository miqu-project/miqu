package com.miqu.android.recitation.ui.reader;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.miqu.android.recitation.databinding.ItemWordMorphologyBinding;
import com.miqu.android.recitation.model.CorpusSegment;
import com.miqu.android.recitation.model.WordRoot;
import com.miqu.android.recitation.util.FontHelper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class MorphologyWordAdapter extends RecyclerView.Adapter<MorphologyWordAdapter.WordViewHolder> {

    public interface OnRootClickListener {
        void onRootClick(String root);
    }

    public interface OnWordClickListener {
        void onWordClick(WordRoot word);
    }

    public static class WordWithGrammar {
        public final WordRoot wordRoot;
        public final List<CorpusSegment> segments;

        public WordWithGrammar(WordRoot wordRoot, List<CorpusSegment> segments) {
            this.wordRoot = wordRoot;
            this.segments = segments;
        }
    }

    private final OnRootClickListener onRootClick;
    private final OnWordClickListener onWordClick;
    private List<WordWithGrammar> items = Collections.emptyList();

    public MorphologyWordAdapter(OnRootClickListener onRootClick, OnWordClickListener onWordClick) {
        this.onRootClick = onRootClick;
        this.onWordClick = onWordClick;
    }

    public void submitList(List<WordWithGrammar> newList) {
        this.items = newList != null ? newList : Collections.emptyList();
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public WordViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ItemWordMorphologyBinding binding = ItemWordMorphologyBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false);
        return new WordViewHolder(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull WordViewHolder holder, int position) {
        holder.bind(items.get(position));
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    public class WordViewHolder extends RecyclerView.ViewHolder {
        private final ItemWordMorphologyBinding binding;

        public WordViewHolder(ItemWordMorphologyBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        public void bind(WordWithGrammar item) {
            WordRoot word = item.wordRoot;
            binding.textWordArabic.setText(word.arabic);
            binding.textWordArabic.setTypeface(
                    FontHelper.getArabicTypeface(binding.getRoot().getContext()));
            binding.textWordEnglish.setText(word.english);

            if (!word.root.trim().isEmpty()) {
                binding.btnViewRoot.setVisibility(View.VISIBLE);
                binding.btnViewRoot.setText("Root: " + word.root);
                binding.btnViewRoot.setOnClickListener(v -> onRootClick.onRootClick(word.root));
            } else {
                binding.btnViewRoot.setVisibility(View.GONE);
            }

            if (item.segments != null && !item.segments.isEmpty()) {
                List<String> lines = new ArrayList<>(item.segments.size());
                for (CorpusSegment seg : item.segments) {
                    lines.add("• " + seg.formatDisplay());
                }
                binding.textWordGrammar.setText(String.join("\n", lines));
                binding.textWordGrammar.setVisibility(View.VISIBLE);
            } else {
                binding.textWordGrammar.setVisibility(View.GONE);
            }

            binding.getRoot().setOnClickListener(v -> onWordClick.onWordClick(word));
        }
    }
}
