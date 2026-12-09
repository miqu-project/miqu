package com.miqu.android.doctor.ui.notes;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import com.miqu.android.doctor.data.NoteEntity;
import com.miqu.android.doctor.databinding.ItemNoteBinding;

public class NotesAdapter extends ListAdapter<NoteEntity, NotesAdapter.NoteViewHolder> {

    public interface OnNoteClickListener {
        void onNoteClick(NoteEntity note);
    }

    private final OnNoteClickListener onNoteClicked;
    private final OnNoteClickListener onNoteLongClicked;

    public NotesAdapter(
            OnNoteClickListener onNoteClicked,
            OnNoteClickListener onNoteLongClicked) {
        super(DIFF_CALLBACK);
        this.onNoteClicked = onNoteClicked;
        this.onNoteLongClicked = onNoteLongClicked;
    }

    @NonNull
    @Override
    public NoteViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ItemNoteBinding binding = ItemNoteBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false);
        return new NoteViewHolder(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull NoteViewHolder holder, int position) {
        holder.bind(getItem(position));
    }

    public class NoteViewHolder extends RecyclerView.ViewHolder {
        private final ItemNoteBinding binding;

        public NoteViewHolder(ItemNoteBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        public void bind(NoteEntity note) {
            binding.tvNoteTitle.setText(note.title);
            binding.chipNoteBadge.setText(note.isBuiltIn ? "Clinical Guide" : note.category);
            binding.ivPinned.setVisibility(note.isPinned ? View.VISIBLE : View.GONE);

            binding.getRoot().setOnClickListener(v -> onNoteClicked.onNoteClick(note));
            binding.getRoot().setOnLongClickListener(v -> {
                onNoteLongClicked.onNoteClick(note);
                return true;
            });
        }
    }

    private static final DiffUtil.ItemCallback<NoteEntity> DIFF_CALLBACK =
            new DiffUtil.ItemCallback<NoteEntity>() {
                @Override
                public boolean areItemsTheSame(@NonNull NoteEntity oldItem, @NonNull NoteEntity newItem) {
                    return oldItem.id == newItem.id;
                }

                @Override
                public boolean areContentsTheSame(@NonNull NoteEntity oldItem, @NonNull NoteEntity newItem) {
                    return oldItem.id == newItem.id
                            && oldItem.notebookId == newItem.notebookId
                            && oldItem.isPinned == newItem.isPinned
                            && oldItem.isBuiltIn == newItem.isBuiltIn
                            && oldItem.updatedAt == newItem.updatedAt
                            && oldItem.title.equals(newItem.title)
                            && oldItem.category.equals(newItem.category);
                }
            };
}
