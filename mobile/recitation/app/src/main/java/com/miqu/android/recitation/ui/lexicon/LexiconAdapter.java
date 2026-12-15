package com.miqu.android.recitation.ui.lexicon;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.miqu.android.recitation.databinding.ItemRootBinding;
import com.miqu.android.recitation.model.RootEntry;
import com.miqu.android.recitation.util.FontHelper;

import java.util.Collections;
import java.util.List;

public class LexiconAdapter extends RecyclerView.Adapter<LexiconAdapter.RootViewHolder> {

    public interface OnRootClickListener {
        void onRootClick(RootEntry entry);
    }

    private final OnRootClickListener onRootClick;
    private List<RootEntry> roots = Collections.emptyList();

    public LexiconAdapter(OnRootClickListener onRootClick) {
        this.onRootClick = onRootClick;
    }

    public void submitList(List<RootEntry> newList) {
        this.roots = newList != null ? newList : Collections.emptyList();
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public RootViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ItemRootBinding binding = ItemRootBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false);
        return new RootViewHolder(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull RootViewHolder holder, int position) {
        holder.bind(roots.get(position));
    }

    @Override
    public int getItemCount() {
        return roots.size();
    }

    public class RootViewHolder extends RecyclerView.ViewHolder {
        private final ItemRootBinding binding;

        public RootViewHolder(ItemRootBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        public void bind(RootEntry entry) {
            bindRootItem(binding, entry);
            binding.getRoot().setOnClickListener(v -> onRootClick.onRootClick(entry));
        }
    }

    public static void bindRootItem(@NonNull ItemRootBinding binding, @NonNull RootEntry entry) {
        binding.textRootArabic.setText(entry.root);
        binding.textRootArabic.setTypeface(
                FontHelper.getArabicTypeface(binding.getRoot().getContext()));
        if (!entry.definition.trim().isEmpty()) {
            binding.textRootDefinition.setVisibility(View.VISIBLE);
            binding.textRootDefinition.setText(entry.definition);
        } else {
            binding.textRootDefinition.setVisibility(View.GONE);
        }
        if (entry.occurrencesCount > 0) {
            binding.textRootOccurrences.setVisibility(View.VISIBLE);
            binding.textRootOccurrences.setText(entry.occurrencesCount + " occurrences");
        } else {
            binding.textRootOccurrences.setVisibility(View.GONE);
        }
    }
}
