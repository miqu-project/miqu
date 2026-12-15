package com.miqu.android.recitation.ui.lexicon;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.miqu.android.recitation.databinding.ItemRootBinding;
import com.miqu.android.recitation.model.RootEntry;
import com.miqu.android.recitation.util.FontHelper;

import java.text.NumberFormat;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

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
        Context context = binding.getRoot().getContext();
        binding.textRootArabic.setText(entry.root);
        binding.textRootArabic.setTypeface(FontHelper.getArabicTypeface(context));
        if (!entry.definition.trim().isEmpty()) {
            binding.textRootDefinition.setVisibility(View.VISIBLE);
            binding.textRootDefinition.setText(entry.definition);
        } else {
            binding.textRootDefinition.setVisibility(View.GONE);
        }
        if (entry.occurrencesCount > 0) {
            binding.textRootOccurrences.setVisibility(View.VISIBLE);
            String formattedCount = NumberFormat.getIntegerInstance(Locale.US)
                    .format(entry.occurrencesCount);
            binding.textRootOccurrences.setText(
                    formattedCount + (entry.occurrencesCount == 1 ? " occurrence" : " occurrences"));

            boolean isNight = (context.getResources().getConfiguration().uiMode
                    & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
            GradientDrawable pillBg = new GradientDrawable();
            pillBg.setColor(Color.parseColor(isNight ? "#1A3A2E" : "#DFF2E8"));
            pillBg.setCornerRadius(TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_DIP, 100, context.getResources().getDisplayMetrics()));
            binding.textRootOccurrences.setBackground(pillBg);
            binding.textRootOccurrences.setTextColor(
                    Color.parseColor(isNight ? "#8ED6B5" : "#1B5E3F"));
        } else {
            binding.textRootOccurrences.setVisibility(View.GONE);
        }
    }
}
