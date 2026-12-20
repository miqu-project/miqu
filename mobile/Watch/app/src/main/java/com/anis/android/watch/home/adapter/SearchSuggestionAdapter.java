package com.anis.android.watch.home.adapter;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.widget.AppCompatImageButton;
import androidx.recyclerview.widget.RecyclerView;

import com.anis.android.watch.R;
import com.anis.android.watch.history.WatchHistoryItem;
import com.bumptech.glide.Glide;

import java.util.ArrayList;
import java.util.List;

public class SearchSuggestionAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    public static final int TYPE_HEADER = 0;
    public static final int TYPE_QUERY = 1;
    public static final int TYPE_WATCH = 2;

    public static final class SuggestionItem {
        public final int type;
        public final String text;
        public final WatchHistoryItem watchItem;

        private SuggestionItem(int type, String text, WatchHistoryItem watchItem) {
            this.type = type;
            this.text = text;
            this.watchItem = watchItem;
        }

        public static SuggestionItem header(String title) {
            return new SuggestionItem(TYPE_HEADER, title, null);
        }

        public static SuggestionItem query(String query) {
            return new SuggestionItem(TYPE_QUERY, query, null);
        }

        public static SuggestionItem watch(WatchHistoryItem item) {
            return new SuggestionItem(TYPE_WATCH, null, item);
        }
    }

    public interface OnSuggestionActionListener {
        void onQueryClick(String query);
        void onQueryInsertClick(String query);
        void onWatchItemClick(WatchHistoryItem item);
    }

    private final List<SuggestionItem> items = new ArrayList<>();
    private final OnSuggestionActionListener listener;

    public SearchSuggestionAdapter(OnSuggestionActionListener listener) {
        this.listener = listener;
    }

    public void setItems(List<SuggestionItem> newItems) {
        items.clear();
        if (newItems != null) {
            items.addAll(newItems);
        }
        notifyDataSetChanged();
    }

    @Override
    public int getItemViewType(int position) {
        return items.get(position).type;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LayoutInflater inflater = LayoutInflater.from(parent.getContext());
        if (viewType == TYPE_HEADER) {
            View v = inflater.inflate(R.layout.item_search_suggestion_header, parent, false);
            return new HeaderViewHolder(v);
        } else if (viewType == TYPE_QUERY) {
            View v = inflater.inflate(R.layout.item_search_suggestion_query, parent, false);
            return new QueryViewHolder(v);
        } else {
            View v = inflater.inflate(R.layout.item_search_suggestion_watch, parent, false);
            return new WatchViewHolder(v);
        }
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        SuggestionItem item = items.get(position);
        if (holder instanceof HeaderViewHolder) {
            ((HeaderViewHolder) holder).titleView.setText(item.text);
        } else if (holder instanceof QueryViewHolder) {
            QueryViewHolder qh = (QueryViewHolder) holder;
            String query = item.text != null ? item.text : "";
            qh.queryText.setText(query);
            qh.itemView.setOnClickListener(v -> {
                if (listener != null) listener.onQueryClick(query);
            });
            qh.insertButton.setOnClickListener(v -> {
                if (listener != null) listener.onQueryInsertClick(query);
            });
        } else if (holder instanceof WatchViewHolder) {
            WatchViewHolder wh = (WatchViewHolder) holder;
            WatchHistoryItem watch = item.watchItem;
            if (watch == null) return;

            wh.titleText.setText(watch.title != null && !watch.title.isEmpty() ? watch.title : watch.videoId);
            StringBuilder subtitle = new StringBuilder();
            if (watch.channelName != null && !watch.channelName.trim().isEmpty()) {
                subtitle.append(watch.channelName.trim());
            }
            if (watch.duration != null && !watch.duration.trim().isEmpty()) {
                if (subtitle.length() > 0) subtitle.append(" • ");
                subtitle.append(watch.duration.trim());
            }
            if (subtitle.length() > 0) {
                wh.subtitleText.setText(subtitle.toString());
                wh.subtitleText.setVisibility(View.VISIBLE);
            } else {
                wh.subtitleText.setVisibility(View.GONE);
            }

            Glide.with(wh.thumbnail.getContext())
                    .load(watch.thumbnailUrl)
                    .placeholder(R.drawable.ic_video_placeholder)
                    .error(R.drawable.ic_video_placeholder)
                    .centerCrop()
                    .into(wh.thumbnail);

            wh.itemView.setOnClickListener(v -> {
                if (listener != null) listener.onWatchItemClick(watch);
            });
        }
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class HeaderViewHolder extends RecyclerView.ViewHolder {
        final TextView titleView;

        HeaderViewHolder(@NonNull View itemView) {
            super(itemView);
            titleView = itemView.findViewById(R.id.suggestion_header_text);
        }
    }

    static class QueryViewHolder extends RecyclerView.ViewHolder {
        final TextView queryText;
        final AppCompatImageButton insertButton;

        QueryViewHolder(@NonNull View itemView) {
            super(itemView);
            queryText = itemView.findViewById(R.id.suggestion_query_text);
            insertButton = itemView.findViewById(R.id.suggestion_query_insert);
        }
    }

    static class WatchViewHolder extends RecyclerView.ViewHolder {
        final ImageView thumbnail;
        final TextView titleText;
        final TextView subtitleText;

        WatchViewHolder(@NonNull View itemView) {
            super(itemView);
            thumbnail = itemView.findViewById(R.id.suggestion_watch_thumb);
            titleText = itemView.findViewById(R.id.suggestion_watch_title);
            subtitleText = itemView.findViewById(R.id.suggestion_watch_subtitle);
        }
    }
}
