package com.anis.android.watch.history;

import android.content.Intent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;

import androidx.annotation.NonNull;
import androidx.appcompat.widget.AppCompatTextView;
import androidx.recyclerview.widget.RecyclerView;

import com.anis.android.watch.R;
import com.anis.android.watch.home.activity.MainActivity;
import com.bumptech.glide.Glide;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class WatchHistoryAdapter extends RecyclerView.Adapter<WatchHistoryAdapter.ViewHolder> {
    private OnItemClickListener listener;

    // Interface for click events
    public interface OnItemClickListener {
        void onItemClick(WatchHistoryItem item);
    }

    // Method to set listener
    public void setOnItemClickListener(OnItemClickListener listener) {
        this.listener = listener;
    }

    private List<WatchHistoryItem> items = new ArrayList<>();

    public void setItems(List<WatchHistoryItem> newItems) {
        this.items = newItems;
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_watch_history, parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        WatchHistoryItem item = items.get(position);

        holder.titleTextView.setText(item.title);
        holder.channelNameTextView.setText(item.channelName);

        String durationViewsString;
        if (item.isReel) {
            durationViewsString = (item.views != null && !item.views.isEmpty())
                    ? ("Short • " + item.views)
                    : "Short";
        } else {
            durationViewsString = item.duration + " • " + item.views;
        }
        holder.durationViewsTextView.setText(durationViewsString);


        // Format timestamp into readable date
        String date = new SimpleDateFormat("MMM dd, yyyy • hh:mm a", Locale.getDefault())
                .format(new Date(item.timestamp));
        holder.timestampTextView.setText(date);

        // Load video thumbnail
        Glide.with(holder.thumbnailImageView.getContext())
                .load(item.thumbnailUrl)
                .placeholder(R.drawable.ic_youtube)
                .into(holder.thumbnailImageView);

        // Load channel thumbnail (if available)
        Glide.with(holder.channelThumbImageView.getContext())
                .load(item.channelThumb)
                .placeholder(R.drawable.ic_youtube)
                .circleCrop()
                .into(holder.channelThumbImageView);
        holder.itemView.setOnClickListener(v -> {
            if (listener != null) {
                listener.onItemClick(item);
            }
        });


    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class ViewHolder extends RecyclerView.ViewHolder {
        AppCompatTextView titleTextView, channelNameTextView, durationViewsTextView,
                timestampTextView;
        ImageView thumbnailImageView, channelThumbImageView;

        ViewHolder(@NonNull View itemView) {
            super(itemView);
            titleTextView = itemView.findViewById(R.id.title_text_view);
            channelNameTextView = itemView.findViewById(R.id.channel_name_text_view);
            durationViewsTextView = itemView.findViewById(R.id.duration_and_view_text_view);

            timestampTextView = itemView.findViewById(R.id.timestamp_text_view);
            thumbnailImageView = itemView.findViewById(R.id.thumbnail_image_view);
            channelThumbImageView = itemView.findViewById(R.id.channel_thumb_image_view);
        }
    }
}
