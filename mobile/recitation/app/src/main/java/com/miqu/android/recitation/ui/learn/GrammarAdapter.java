package com.miqu.android.recitation.ui.learn;

import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.miqu.android.recitation.databinding.ItemGrammarRuleBinding;
import com.miqu.android.recitation.model.GrammarRule;

import java.util.List;

public class GrammarAdapter extends RecyclerView.Adapter<GrammarAdapter.GrammarViewHolder> {

    private final List<GrammarRule> rules;

    public GrammarAdapter(List<GrammarRule> rules) {
        this.rules = rules;
    }

    @NonNull
    @Override
    public GrammarViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ItemGrammarRuleBinding binding = ItemGrammarRuleBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false);
        return new GrammarViewHolder(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull GrammarViewHolder holder, int position) {
        holder.bind(rules.get(position));
    }

    @Override
    public int getItemCount() {
        return rules.size();
    }

    public static class GrammarViewHolder extends RecyclerView.ViewHolder {
        private final ItemGrammarRuleBinding binding;

        public GrammarViewHolder(ItemGrammarRuleBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        public void bind(GrammarRule rule) {
            binding.textGrammarTagBadge.setText(rule.tag + " • " + rule.title);
            binding.textGrammarArabicName.setText(rule.arabicName);
            binding.textGrammarDescription.setText(rule.description);
            binding.textGrammarExample.setText(rule.example);
        }
    }
}
