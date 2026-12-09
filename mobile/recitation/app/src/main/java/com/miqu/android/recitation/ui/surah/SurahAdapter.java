package com.miqu.android.recitation.ui.surah;

import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.miqu.android.recitation.databinding.ItemSurahBinding;
import com.miqu.android.recitation.model.Surah;
import com.miqu.android.recitation.util.FontHelper;

import java.util.Collections;
import java.util.List;

public class SurahAdapter extends RecyclerView.Adapter<SurahAdapter.SurahViewHolder> {

    public interface OnSurahClickListener {
        void onSurahClick(Surah surah);
    }

    public interface OnSurahLongClickListener {
        void onSurahLongClick(Surah surah);
    }

    private final OnSurahClickListener onSurahClick;
    private final OnSurahLongClickListener onSurahLongClick;
    private List<Surah> surahs = Collections.emptyList();

    public SurahAdapter(OnSurahClickListener onSurahClick) {
        this(onSurahClick, null);
    }

    public SurahAdapter(OnSurahClickListener onSurahClick, OnSurahLongClickListener onSurahLongClick) {
        this.onSurahClick = onSurahClick;
        this.onSurahLongClick = onSurahLongClick;
    }

    public void submitList(List<Surah> newList) {
        this.surahs = newList != null ? newList : Collections.emptyList();
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public SurahViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ItemSurahBinding binding = ItemSurahBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false);
        return new SurahViewHolder(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull SurahViewHolder holder, int position) {
        holder.bind(surahs.get(position));
    }

    @Override
    public int getItemCount() {
        return surahs.size();
    }

    public class SurahViewHolder extends RecyclerView.ViewHolder {
        private final ItemSurahBinding binding;

        public SurahViewHolder(ItemSurahBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        public void bind(Surah surah) {
            binding.textSurahNumber.setText(String.valueOf(surah.id));
            binding.textSurahTransliteration.setText(surah.transliteration);
            binding.textSurahMeaning.setText(surah.english);
            String typeStr = surah.type.isEmpty()
                    ? ""
                    : Character.toUpperCase(surah.type.charAt(0)) + surah.type.substring(1);
            binding.textSurahMeta.setText(typeStr + " • " + surah.totalVerses + " Verses");
            binding.textSurahArabic.setText(surah.name);
            binding.textSurahArabic.setTypeface(
                    FontHelper.getArabicTypeface(binding.getRoot().getContext()));

            binding.getRoot().setOnClickListener(v -> onSurahClick.onSurahClick(surah));
            binding.getRoot().setOnLongClickListener(v -> {
                if (onSurahLongClick != null) {
                    onSurahLongClick.onSurahLongClick(surah);
                    return true;
                }
                return false;
            });
        }
    }
}
