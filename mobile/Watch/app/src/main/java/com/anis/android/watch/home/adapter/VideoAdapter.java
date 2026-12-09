package com.anis.android.watch.home.adapter;


import android.content.Context;
import android.text.TextUtils;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.widget.AppCompatImageView;
import androidx.recyclerview.widget.RecyclerView;

import com.anis.android.watch.R;
import com.anis.android.watch.home.model.MediaItem;
import com.bumptech.glide.Glide;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

public class VideoAdapter extends RecyclerView.Adapter<VideoAdapter.VideoViewHolder> {

    private final Context context;
    private final List<MediaItem> videos;
    private final OnItemClickListener listener;

    public interface OnItemClickListener {
        void onItemClick(MediaItem item);
    }

    public VideoAdapter(Context context, List<MediaItem> videos, OnItemClickListener listener) {
        this.context = context;
        this.videos = videos;
        this.listener = listener;
    }

    @NonNull
    @Override
    public VideoViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(context).inflate(R.layout.item_video_card, parent, false);
        return new VideoViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull VideoViewHolder holder, int position) {
        MediaItem item = videos.get(position);

        holder.title.setText(item.title);
        holder.channel.setText(item.channelName);
        holder.views.setText(item.views);
        holder.duration.setText(item.duration);
        holder.publishedTime.setVisibility(View.VISIBLE);
        holder.publishedTime.setText(item.publishedTime);
        Log.d("Publsihed time", item.publishedTime);


        Glide.with(context).load(item.thumbnailUrl).into(holder.thumbnail);

        if (!item.channelThumbnail.isEmpty()) {
            holder.channelThumbnail.setVisibility(View.VISIBLE);
            Glide.with(context).load(item.channelThumbnail).circleCrop().into(holder.channelThumbnail);
        } else {
            holder.channelThumbnail.setVisibility(View.GONE);
        }

        holder.reelBadge.setVisibility(item.isReel ? View.VISIBLE : View.GONE);

        holder.itemView.setOnClickListener(v -> listener.onItemClick(item));
    }

    @Override
    public int getItemCount() {
        return videos.size();
    }

    static class VideoViewHolder extends RecyclerView.ViewHolder {
        AppCompatImageView thumbnail, channelThumbnail;
        TextView title, channel, views, duration, reelBadge, publishedTime;

        VideoViewHolder(@NonNull View itemView) {
            super(itemView);
            thumbnail = itemView.findViewById(R.id.thumbnailImageView);
            title = itemView.findViewById(R.id.titleTextView);
            channel = itemView.findViewById(R.id.channelTextView);
            views = itemView.findViewById(R.id.viewsTextView);
            duration = itemView.findViewById(R.id.durationTextView);
            reelBadge = itemView.findViewById(R.id.reel_badge);
            channelThumbnail = itemView.findViewById(R.id.channelThumbnailImv);
            publishedTime = itemView.findViewById(R.id.publishedTime);
        }
    }

}
