package com.miqu.android.recitation.ui.search;

import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.StyleSpan;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.miqu.android.recitation.databinding.ItemDeepSearchResultBinding;
import com.miqu.android.recitation.model.RootEntry;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class DeepSearchAdapter extends RecyclerView.Adapter<DeepSearchAdapter.ResultViewHolder> {

    public static class ResultItem {
        public final int surahNumber;
        public final String surahName;
        public final int verseNumber;
        public final String text;
        public final String badge;
        public final float score;
        public final String titleOverride;
        public final RootEntry rootEntry;

        public ResultItem(int surahNumber, String surahName, int verseNumber, String text, String badge, float score) {
            this(surahNumber, surahName, verseNumber, text, badge, score, null, null);
        }

        public ResultItem(int surahNumber, String surahName, int verseNumber, String text, String badge,
                          float score, String titleOverride, RootEntry rootEntry) {
            this.surahNumber = surahNumber;
            this.surahName = surahName;
            this.verseNumber = verseNumber;
            this.text = text;
            this.badge = badge;
            this.score = score;
            this.titleOverride = titleOverride;
            this.rootEntry = rootEntry;
        }
    }

    public interface OnResultClickListener {
        void onResultClick(ResultItem item);
    }

    private final List<ResultItem> items = new ArrayList<>();
    private final OnResultClickListener listener;
    private String[] highlightTokens = new String[0];

    public DeepSearchAdapter(OnResultClickListener listener) {
        this.listener = listener;
    }

    public void submitList(List<ResultItem> list, String query) {
        items.clear();
        items.addAll(list);
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        highlightTokens = q.isEmpty() ? new String[0] : q.split("\\s+");
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public ResultViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ItemDeepSearchResultBinding binding = ItemDeepSearchResultBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false);
        return new ResultViewHolder(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull ResultViewHolder holder, int position) {
        holder.bind(items.get(position));
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    class ResultViewHolder extends RecyclerView.ViewHolder {
        private final ItemDeepSearchResultBinding binding;

        ResultViewHolder(ItemDeepSearchResultBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        void bind(ResultItem item) {
            String title = item.titleOverride != null
                    ? item.titleOverride
                    : (item.surahName + " • " + item.surahNumber + ":" + item.verseNumber);
            binding.textVerseRef.setText(title);
            if (item.badge != null && !item.badge.isEmpty()) {
                binding.textScoreBadge.setText(item.badge);
                binding.textScoreBadge.setVisibility(View.VISIBLE);
            } else {
                binding.textScoreBadge.setVisibility(View.GONE);
            }
            binding.textSnippet.setText(highlight(item.text));
            binding.getRoot().setOnClickListener(v -> listener.onResultClick(item));
        }

        private CharSequence highlight(String source) {
            if (source == null || highlightTokens.length == 0) return source;
            SpannableStringBuilder ssb = new SpannableStringBuilder(source);
            String lower = source.toLowerCase(Locale.ROOT);
            for (String token : highlightTokens) {
                if (token.isEmpty()) continue;
                int index = lower.indexOf(token);
                while (index >= 0) {
                    ssb.setSpan(
                            new StyleSpan(Typeface.BOLD),
                            index,
                            index + token.length(),
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    index = lower.indexOf(token, index + token.length());
                }
            }
            return ssb;
        }
    }
}
