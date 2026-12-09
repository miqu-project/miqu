package com.miqu.android.recitation.ui.lexicon;

import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.miqu.android.recitation.databinding.ItemRootDetailHeaderBinding;
import com.miqu.android.recitation.databinding.ItemRootOccurrenceBinding;
import com.miqu.android.recitation.model.WordRoot;
import com.miqu.android.recitation.util.FontHelper;

import java.util.ArrayList;
import java.util.List;

public class RootOccurrencesAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    public interface OnOccurrenceClickListener {
        void onOccurrenceClick(WordRoot wordRoot);
    }

    private static final int VIEW_TYPE_HEADER = 0;
    private static final int VIEW_TYPE_OCCURRENCE = 1;

    private final String headerRoot;
    private final String headerDefinition;
    private final OnOccurrenceClickListener onOccurrenceClick;

    private int totalCount = 0;
    private final List<WordRoot> occurrences = new ArrayList<>();

    public RootOccurrencesAdapter(
            String headerRoot,
            String headerDefinition,
            OnOccurrenceClickListener onOccurrenceClick) {
        this.headerRoot = headerRoot;
        this.headerDefinition = headerDefinition;
        this.onOccurrenceClick = onOccurrenceClick;
    }

    public void updateTotalCount(int count) {
        this.totalCount = count;
        notifyItemChanged(0);
    }

    public void submitList(List<WordRoot> newList) {
        occurrences.clear();
        if (newList != null) occurrences.addAll(newList);
        notifyDataSetChanged();
    }

    public void appendList(List<WordRoot> additionalList) {
        if (additionalList == null || additionalList.isEmpty()) return;
        int startPos = 1 + occurrences.size();
        occurrences.addAll(additionalList);
        notifyItemRangeInserted(startPos, additionalList.size());
    }

    @Override
    public int getItemCount() {
        return 1 + occurrences.size();
    }

    @Override
    public int getItemViewType(int position) {
        return position == 0 ? VIEW_TYPE_HEADER : VIEW_TYPE_OCCURRENCE;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LayoutInflater inflater = LayoutInflater.from(parent.getContext());
        if (viewType == VIEW_TYPE_HEADER) {
            return new HeaderViewHolder(ItemRootDetailHeaderBinding.inflate(inflater, parent, false));
        }
        return new OccurrenceViewHolder(ItemRootOccurrenceBinding.inflate(inflater, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        if (holder instanceof HeaderViewHolder) {
            ((HeaderViewHolder) holder).bind();
        } else if (holder instanceof OccurrenceViewHolder) {
            ((OccurrenceViewHolder) holder).bind(occurrences.get(position - 1));
        }
    }

    public class HeaderViewHolder extends RecyclerView.ViewHolder {
        private final ItemRootDetailHeaderBinding binding;

        public HeaderViewHolder(ItemRootDetailHeaderBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        public void bind() {
            binding.textRootArabicLarge.setText(headerRoot);
            binding.textRootArabicLarge.setTypeface(
                    FontHelper.getArabicTypeface(binding.getRoot().getContext()));
            binding.textRootFullDefinition.setText(headerDefinition);
            binding.textRootTotalOccurrences.setText(
                    totalCount > 0 ? totalCount + " Occurrences" : "Occurrences");
        }
    }

    public class OccurrenceViewHolder extends RecyclerView.ViewHolder {
        private final ItemRootOccurrenceBinding binding;

        public OccurrenceViewHolder(ItemRootOccurrenceBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        public void bind(WordRoot wordRoot) {
            binding.textOccurrenceSurahVerse.setText("Ayah " + wordRoot.surah + ":" + wordRoot.verse);
            binding.textOccurrenceArabic.setText(wordRoot.arabic);
            binding.textOccurrenceArabic.setTypeface(
                    FontHelper.getArabicTypeface(binding.getRoot().getContext()));
            binding.textOccurrenceEnglish.setText(wordRoot.english);

            binding.getRoot().setOnClickListener(v -> onOccurrenceClick.onOccurrenceClick(wordRoot));
        }
    }
}
