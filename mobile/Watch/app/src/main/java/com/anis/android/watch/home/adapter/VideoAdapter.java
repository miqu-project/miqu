package com.anis.android.watch.home.adapter;


import android.content.Context;
import android.text.TextUtils;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.widget.AppCompatImageButton;
import androidx.appcompat.widget.AppCompatImageView;
import androidx.recyclerview.widget.RecyclerView;

import com.anis.android.watch.R;
import com.anis.android.watch.home.homeutils.BookmarkActionsHelper;
import com.anis.android.watch.home.model.MediaItem;
import com.anis.android.watch.playlist.PlaylistItem;
import com.anis.android.watch.playlist.PlaylistManager;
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
        bindCard(context, holder, item, v -> {
            if (listener != null) listener.onItemClick(item);
        });
    }

    /**
     * Binds a video card ViewHolder cleanly for both feed and standalone video lists.
     */
    static void bindCard(@NonNull Context context,
                         @NonNull VideoViewHolder holder,
                         @NonNull MediaItem item,
                         View.OnClickListener clickListener) {
        String channelText = cleanMeta(item.channelName);
        String viewsText = cleanMeta(item.views);
        String durationText = cleanMeta(item.duration);
        String publishedText = cleanMeta(item.publishedTime);

        holder.title.setText(item.title);
        holder.channel.setText(channelText);
        holder.channel.setVisibility(channelText.isEmpty() ? View.GONE : View.VISIBLE);

        holder.duration.setText(durationText);
        holder.duration.setVisibility(durationText.isEmpty() ? View.GONE : View.VISIBLE);

        holder.views.setText(viewsText);
        holder.views.setVisibility(viewsText.isEmpty() ? View.GONE : View.VISIBLE);

        holder.publishedTime.setText(publishedText);
        holder.publishedTime.setVisibility(publishedText.isEmpty() ? View.GONE : View.VISIBLE);
        if (holder.sepPublished != null) {
            holder.sepPublished.setVisibility((!publishedText.isEmpty() && !viewsText.isEmpty()) ? View.VISIBLE : View.GONE);
        }

        Glide.with(context).load(item.thumbnailUrl).into(holder.thumbnail);

        if (item.channelThumbnail != null && !item.channelThumbnail.isEmpty()) {
            holder.channelThumbnail.setVisibility(View.VISIBLE);
            Glide.with(context).load(item.channelThumbnail).circleCrop().into(holder.channelThumbnail);
        } else {
            holder.channelThumbnail.setVisibility(View.GONE);
        }

        holder.reelBadge.setVisibility(item.isReel ? View.VISIBLE : View.GONE);
        if (holder.bookmarkButton != null) {
            PlaylistManager pm = new PlaylistManager(context);
            boolean saved = pm.isInAnyPlaylist(item.id);
            holder.bookmarkButton.setImageResource(
                    saved ? R.drawable.ic_bookmark_filled : R.drawable.ic_bookmark_border);
            holder.bookmarkButton.setOnClickListener(v -> {
                PlaylistItem plItem = new PlaylistItem(
                        item.id,
                        item.title,
                        item.thumbnailUrl,
                        item.channelName,
                        item.channelThumbnail,
                        item.duration,
                        item.views,
                        item.isReel
                );
                BookmarkActionsHelper.show(context, plItem, () -> {
                    boolean nowSaved = new PlaylistManager(context).isInAnyPlaylist(item.id);
                    holder.bookmarkButton.setImageResource(
                            nowSaved ? R.drawable.ic_bookmark_filled : R.drawable.ic_bookmark_border);
                });
            });
        }
        holder.itemView.setOnClickListener(clickListener);
    }

    private static String cleanMeta(String raw) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || "null".equalsIgnoreCase(trimmed)) return "";
        return trimmed;
    }

    @Override
    public int getItemCount() {
        return videos.size();
    }

    static class VideoViewHolder extends RecyclerView.ViewHolder {
        AppCompatImageView thumbnail, channelThumbnail;
        AppCompatImageButton bookmarkButton;
        TextView title, channel, views, duration, reelBadge, publishedTime, sepPublished;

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
            sepPublished = itemView.findViewById(R.id.sep_published);
            bookmarkButton = itemView.findViewById(R.id.bookmarkButton);
        }
    }

}
