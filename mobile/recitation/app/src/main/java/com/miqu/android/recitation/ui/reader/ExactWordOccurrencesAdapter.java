package com.miqu.android.recitation.ui.reader;

import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.miqu.android.recitation.data.SurahRepository;
import com.miqu.android.recitation.databinding.ItemExactWordOccurrenceBinding;
import com.miqu.android.recitation.model.Surah;
import com.miqu.android.recitation.model.WordRoot;
import com.miqu.android.recitation.util.FontHelper;

import java.util.ArrayList;
import java.util.List;

public class ExactWordOccurrencesAdapter extends RecyclerView.Adapter<ExactWordOccurrencesAdapter.ViewHolder> {

    public interface OnOccurrenceClickListener {
        void onOccurrenceClick(WordRoot item);
    }

    private final SurahRepository surahRepo;
    private final OnOccurrenceClickListener onOccurrenceClick;
    private final List<WordRoot> items = new ArrayList<>();

    public ExactWordOccurrencesAdapter(
            SurahRepository surahRepo,
            OnOccurrenceClickListener onOccurrenceClick) {
        this.surahRepo = surahRepo;
        this.onOccurrenceClick = onOccurrenceClick;
    }

    public void submitList(List<WordRoot> newList) {
        items.clear();
        if (newList != null) items.addAll(newList);
        notifyDataSetChanged();
    }

    public void appendList(List<WordRoot> additionalList) {
        if (additionalList == null || additionalList.isEmpty()) return;
        int startPos = items.size();
        items.addAll(additionalList);
        notifyItemRangeInserted(startPos, additionalList.size());
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ItemExactWordOccurrenceBinding binding = ItemExactWordOccurrenceBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false);
        return new ViewHolder(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        holder.bind(items.get(position));
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    public class ViewHolder extends RecyclerView.ViewHolder {
        private final ItemExactWordOccurrenceBinding binding;

        public ViewHolder(ItemExactWordOccurrenceBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        public void bind(WordRoot item) {
            Surah surah = surahRepo.getSurahById(item.surah);
            String surahLabel = surah != null ? surah.transliteration : "Surah " + item.surah;
            binding.textWordSurahVerse.setText("Ayah " + item.surah + ":" + item.verse + " • " + surahLabel);
            binding.textWordArabicOccur.setText(item.arabic);
            binding.textWordArabicOccur.setTypeface(
                    FontHelper.getArabicTypeface(binding.getRoot().getContext()));
            binding.textWordOccurMeaning.setText("Meaning in this context: “" + item.english + "”");

            binding.getRoot().setOnClickListener(v -> onOccurrenceClick.onOccurrenceClick(item));
        }
    }
}
