package com.anis.android.watch.home.adapter;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.anis.android.watch.R;
import com.anis.android.watch.home.model.FeedItem;
import com.anis.android.watch.home.model.MediaItem;

import java.util.List;

public class FeedAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    private final Context context;
    private final List<FeedItem> feedItems;
    private final OnItemClickListener listener;

    private static final int TYPE_REELS_SHELF = 1;
    private static final int TYPE_VIDEO_CARD = 2;

    public interface OnItemClickListener {
        void onVideoClick(MediaItem video);
        void onReelClick(List<MediaItem> reelList, int position);
    }


    public FeedAdapter(Context context, List<FeedItem> feedItems, OnItemClickListener listener) {
        this.context = context;
        this.feedItems = feedItems;
        this.listener = listener;
    }

    @Override
    public int getItemViewType(int position) {
        FeedItem item = feedItems.get(position);
        if (item instanceof FeedItem.ReelsShelf) return TYPE_REELS_SHELF;
        else return TYPE_VIDEO_CARD;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LayoutInflater inflater = LayoutInflater.from(context);
        if (viewType == TYPE_REELS_SHELF) {
            View view = inflater.inflate(R.layout.item_reels_shelf, parent, false);
            return new ReelsShelfViewHolder(view);
        } else {
            View view = inflater.inflate(R.layout.item_video_card, parent, false);
            return new VideoCardViewHolder(view);
        }
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        FeedItem item = feedItems.get(position);

        if (holder instanceof ReelsShelfViewHolder) {
            FeedItem.ReelsShelf shelf = (FeedItem.ReelsShelf) item;
            ((ReelsShelfViewHolder) holder).bind(shelf.reels);
        } else if (holder instanceof VideoCardViewHolder) {
            FeedItem.VideoCard videoCard = (FeedItem.VideoCard) item;
            ((VideoCardViewHolder) holder).bind(videoCard.video);
        }
    }

    @Override
    public int getItemCount() {
        return feedItems.size();
    }

    // --- Horizontal reels ---
    class ReelsShelfViewHolder extends RecyclerView.ViewHolder {
        RecyclerView recyclerReels;

        ReelsShelfViewHolder(@NonNull View itemView) {
            super(itemView);
            recyclerReels = itemView.findViewById(R.id.recyclerReels);

        }

        void bind(List<MediaItem> reels) {
            GridLayoutManager layoutManager =
                    new GridLayoutManager(context, 2, GridLayoutManager.HORIZONTAL, false);
            recyclerReels.setLayoutManager(layoutManager);

            recyclerReels.setAdapter(new ReelsAdapter(context, reels, (item, position) -> {
                if (listener != null) listener.onReelClick(reels, position);
            }));
        }


    }

    // --- Vertical video card ---
    class VideoCardViewHolder extends RecyclerView.ViewHolder {
        VideoAdapter.VideoViewHolder innerViewHolder;

        VideoCardViewHolder(@NonNull View itemView) {
            super(itemView);
            innerViewHolder = new VideoAdapter.VideoViewHolder(itemView);
        }

        void bind(MediaItem video) {
            innerViewHolder.title.setText(video.title);
            innerViewHolder.channel.setText(video.channelName);
            innerViewHolder.views.setText(video.views);
            innerViewHolder.duration.setText(video.duration);

            innerViewHolder.reelBadge.setVisibility(video.isReel ? View.VISIBLE : View.GONE);

            com.bumptech.glide.Glide.with(context).load(video.thumbnailUrl).into(innerViewHolder.thumbnail);
            if (video.channelThumbnail != null && !video.channelThumbnail.isEmpty()) {
                innerViewHolder.channelThumbnail.setVisibility(View.VISIBLE);
                com.bumptech.glide.Glide.with(context).load(video.channelThumbnail).circleCrop().into(innerViewHolder.channelThumbnail);
            } else {
                innerViewHolder.channelThumbnail.setVisibility(View.GONE);
            }

            itemView.setOnClickListener(v -> {
                if (listener != null) listener.onVideoClick(video);
            });
        }
    }
}
