package com.miqu.android.recitation.ui.favorites;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.miqu.android.recitation.data.UserSettings;
import com.miqu.android.recitation.databinding.ItemFavoriteBinding;
import com.miqu.android.recitation.model.FavoriteVerse;
import com.miqu.android.recitation.util.FontHelper;

import java.util.ArrayList;
import java.util.List;

public class FavoritesAdapter extends RecyclerView.Adapter<FavoritesAdapter.FavoriteViewHolder> {

    public interface OnFavoriteActionListener {
        void onOpen(FavoriteVerse item);
        void onEditNote(FavoriteVerse item);
        void onRemove(FavoriteVerse item, int position);
    }

    private final List<FavoriteVerse> items = new ArrayList<>();
    private final UserSettings userSettings;
    private final OnFavoriteActionListener listener;

    public FavoritesAdapter(Context context, OnFavoriteActionListener listener) {
        this.userSettings = new UserSettings(context);
        this.listener = listener;
    }

    public void submitList(List<FavoriteVerse> list) {
        items.clear();
        items.addAll(list);
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public FavoriteViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ItemFavoriteBinding binding = ItemFavoriteBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false);
        return new FavoriteViewHolder(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull FavoriteViewHolder holder, int position) {
        holder.bind(items.get(position));
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    class FavoriteViewHolder extends RecyclerView.ViewHolder {
        private final ItemFavoriteBinding binding;

        FavoriteViewHolder(ItemFavoriteBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        void bind(FavoriteVerse item) {
            Context context = binding.getRoot().getContext();
            String surahLabel = item.surahName.isEmpty()
                    ? "Surah " + item.surahNumber
                    : item.surahName;
            binding.textReference.setText(surahLabel + " • " + item.surahNumber + ":" + item.verseNumber);

            binding.textArabic.setText(item.arabic);
            binding.textArabic.setTypeface(FontHelper.getArabicTypeface(context));

            binding.textTranslation.setText(item.translation);
            binding.textTranslation.setVisibility(item.translation.isEmpty() ? View.GONE : View.VISIBLE);

            if (item.hasNote()) {
                binding.textNote.setText("Note: " + item.note);
                binding.textNote.setVisibility(View.VISIBLE);
            } else {
                binding.textNote.setVisibility(View.GONE);
            }

            binding.getRoot().setOnClickListener(v -> listener.onOpen(item));
            binding.getRoot().setOnLongClickListener(v -> {
                int pos = getBindingAdapterPosition();
                if (pos != RecyclerView.NO_POSITION) {
                    listener.onRemove(item, pos);
                }
                return true;
            });
            binding.btnEditNote.setOnClickListener(v -> listener.onEditNote(item));
            binding.btnRemoveFavorite.setOnClickListener(v -> {
                int pos = getBindingAdapterPosition();
                if (pos != RecyclerView.NO_POSITION) {
                    listener.onRemove(item, pos);
                }
            });
        }
    }
}
