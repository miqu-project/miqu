package com.anis.android.watch.home.adapter;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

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

import java.util.List;

public class ReelsAdapter extends RecyclerView.Adapter<ReelsAdapter.ReelViewHolder> {

    private final Context context;
    private final List<MediaItem> reels;
    private final OnItemClickListener listener;

    public interface OnItemClickListener {
        void onItemClick(MediaItem item, int position);
    }

    public ReelsAdapter(Context context, List<MediaItem> reels, OnItemClickListener listener) {
        this.context = context;
        this.reels = reels;
        this.listener = listener;
    }

    @NonNull
    @Override
    public ReelViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(context).inflate(R.layout.item_reel, parent, false);
        return new ReelViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ReelViewHolder holder, int position) {
        MediaItem item = reels.get(position);

        // Size each card based on the shorter screen dimension so landscape stays proportional
        android.util.DisplayMetrics dm = context.getResources().getDisplayMetrics();
        int baseWidth = Math.min(dm.widthPixels, dm.heightPixels);
        int cardWidth = (int) (baseWidth * 0.45f);
        ViewGroup.LayoutParams params = holder.itemView.getLayoutParams();
        params.width = cardWidth;
        params.height = (int) (cardWidth * 1.65f);
        holder.itemView.setLayoutParams(params);

        Glide.with(context)
                .load(item.thumbnailUrl)
                .centerCrop()
                .into(holder.thumbnail);

        holder.itemView.setOnClickListener(v -> listener.onItemClick(item, position));
        if (holder.bookmarkButton != null) {
            boolean saved = new PlaylistManager(context).isInAnyPlaylist(item.id);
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
                        true
                );
                BookmarkActionsHelper.show(context, plItem, () -> {
                    boolean nowSaved = new PlaylistManager(context).isInAnyPlaylist(item.id);
                    holder.bookmarkButton.setImageResource(
                            nowSaved ? R.drawable.ic_bookmark_filled : R.drawable.ic_bookmark_border);
                });
            });
        }
    }


    @Override
    public int getItemCount() {
        return reels.size();
    }

    static class ReelViewHolder extends RecyclerView.ViewHolder {
        AppCompatImageView thumbnail;
        AppCompatImageButton bookmarkButton;
        ReelViewHolder(@NonNull View itemView) {
            super(itemView);
            thumbnail = itemView.findViewById(R.id.reelThumbnail);
            bookmarkButton = itemView.findViewById(R.id.reelBookmarkButton);
        }
    }
}
