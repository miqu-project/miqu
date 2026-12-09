package com.miqu.android.doctor.ui.notes;

import android.graphics.Typeface;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.style.StyleSpan;
import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import com.miqu.android.doctor.data.SearchResultNote;
import com.miqu.android.doctor.databinding.ItemSearchResultBinding;

import java.util.List;
import java.util.Locale;

public class SearchResultsAdapter extends ListAdapter<SearchResultNote, SearchResultsAdapter.ViewHolder> {

    public interface OnResultClickListener {
        void onResultClick(SearchResultNote result);
    }

    private final OnResultClickListener onResultClicked;
    private String currentQuery = "";

    public SearchResultsAdapter(OnResultClickListener onResultClicked) {
        super(DIFF_CALLBACK);
        this.onResultClicked = onResultClicked;
    }

    public void submitResults(List<SearchResultNote> list, String query) {
        currentQuery = query == null ? "" : query.trim();
        submitList(list);
    }

    public static class ViewHolder extends RecyclerView.ViewHolder {
        public final ItemSearchResultBinding binding;

        public ViewHolder(ItemSearchResultBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ItemSearchResultBinding binding = ItemSearchResultBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false);
        return new ViewHolder(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        SearchResultNote item = getItem(position);
        holder.binding.tvSearchNoteTitle.setText(highlightText(item.note.title, currentQuery));
        holder.binding.chipNotebookName.setText(item.notebookName);
        holder.binding.tvSearchSnippet.setText(highlightText(item.matchSnippet, currentQuery));
        holder.itemView.setOnClickListener(v -> onResultClicked.onResultClick(item));
    }

    private CharSequence highlightText(String fullText, String query) {
        if (query.isEmpty()) return fullText;
        String lowerText = fullText.toLowerCase(Locale.ROOT);
        String lowerQuery = query.toLowerCase(Locale.ROOT);
        if (!lowerText.contains(lowerQuery)) {
            return fullText;
        }
        SpannableString spannable = new SpannableString(fullText);
        int start = lowerText.indexOf(lowerQuery);
        while (start >= 0) {
            int end = start + lowerQuery.length();
            spannable.setSpan(
                    new StyleSpan(Typeface.BOLD),
                    start,
                    end,
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
            );
            start = lowerText.indexOf(lowerQuery, end);
        }
        return spannable;
    }

    private static final DiffUtil.ItemCallback<SearchResultNote> DIFF_CALLBACK =
            new DiffUtil.ItemCallback<SearchResultNote>() {
                @Override
                public boolean areItemsTheSame(@NonNull SearchResultNote oldItem, @NonNull SearchResultNote newItem) {
                    return oldItem.note.id == newItem.note.id;
                }

                @Override
                public boolean areContentsTheSame(@NonNull SearchResultNote oldItem, @NonNull SearchResultNote newItem) {
                    return oldItem.note.id == newItem.note.id
                            && oldItem.note.updatedAt == newItem.note.updatedAt
                            && oldItem.notebookName.equals(newItem.notebookName)
                            && oldItem.matchSnippet.equals(newItem.matchSnippet);
                }
            };
}
