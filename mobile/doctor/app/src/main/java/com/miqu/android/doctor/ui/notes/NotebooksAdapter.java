package com.miqu.android.doctor.ui.notes;

import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import com.miqu.android.doctor.R;
import com.miqu.android.doctor.data.NotebookEntity;
import com.miqu.android.doctor.databinding.ItemNotebookBinding;

public class NotebooksAdapter extends ListAdapter<NotebookEntity, NotebooksAdapter.ViewHolder> {

    public interface OnNotebookClickListener {
        void onNotebookClick(NotebookEntity notebook);
    }

    private final OnNotebookClickListener onNotebookClicked;
    private final OnNotebookClickListener onNotebookLongClicked;

    public NotebooksAdapter(
            OnNotebookClickListener onNotebookClicked,
            OnNotebookClickListener onNotebookLongClicked) {
        super(DIFF_CALLBACK);
        this.onNotebookClicked = onNotebookClicked;
        this.onNotebookLongClicked = onNotebookLongClicked;
    }

    public static class ViewHolder extends RecyclerView.ViewHolder {
        public final ItemNotebookBinding binding;

        public ViewHolder(ItemNotebookBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ItemNotebookBinding binding = ItemNotebookBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false);
        return new ViewHolder(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        NotebookEntity item = getItem(position);
        holder.binding.tvNotebookName.setText(item.name);
        String countText = item.isBuiltIn
                ? item.noteCount + " clinical guides"
                : item.noteCount + " " + (item.noteCount == 1 ? "note" : "notes");
        holder.binding.tvNotebookCount.setText(countText);
        holder.binding.ivNotebookIcon.setImageResource(R.drawable.ic_notes);

        holder.itemView.setOnClickListener(v -> onNotebookClicked.onNotebookClick(item));
        holder.itemView.setOnLongClickListener(v -> {
            onNotebookLongClicked.onNotebookClick(item);
            return true;
        });
    }

    private static final DiffUtil.ItemCallback<NotebookEntity> DIFF_CALLBACK =
            new DiffUtil.ItemCallback<NotebookEntity>() {
                @Override
                public boolean areItemsTheSame(@NonNull NotebookEntity oldItem, @NonNull NotebookEntity newItem) {
                    return oldItem.id == newItem.id;
                }

                @Override
                public boolean areContentsTheSame(@NonNull NotebookEntity oldItem, @NonNull NotebookEntity newItem) {
                    return oldItem.id == newItem.id
                            && oldItem.noteCount == newItem.noteCount
                            && oldItem.isBuiltIn == newItem.isBuiltIn
                            && oldItem.updatedAt == newItem.updatedAt
                            && oldItem.name.equals(newItem.name);
                }
            };
}
