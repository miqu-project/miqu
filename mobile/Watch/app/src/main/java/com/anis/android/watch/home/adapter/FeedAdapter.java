package com.anis.android.watch.home.adapter;

import android.content.Context;
import android.os.Parcelable;
import android.util.DisplayMetrics;
import android.util.SparseArray;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.appcompat.widget.AppCompatImageView;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.anis.android.watch.R;
import com.anis.android.watch.home.model.FeedItem;
import com.anis.android.watch.home.model.MediaItem;
import com.bumptech.glide.Glide;

import java.util.Collections;
import java.util.List;

public class FeedAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    private final Context context;
    private final List<FeedItem> feedItems;
    private final OnItemClickListener listener;
    private boolean shortsGridMode = false;
    private final SparseArray<Parcelable> shelfScrollStates = new SparseArray<>();

    private static final int TYPE_REELS_SHELF = 1;
    private static final int TYPE_VIDEO_CARD = 2;
    private static final int TYPE_REEL_GRID_ITEM = 3;
    private static final int TYPE_SHORTS_GRID_HEADER = 4;

    public interface OnItemClickListener {
        void onVideoClick(MediaItem video);
        void onReelClick(List<MediaItem> reelList, int position);
    }


    public FeedAdapter(Context context, List<FeedItem> feedItems, OnItemClickListener listener) {
        this.context = context;
        this.feedItems = feedItems;
        this.listener = listener;
    }

    public void setShortsGridMode(boolean enabled) {
        this.shortsGridMode = enabled;
    }

    private boolean hasShortsGridHeader() {
        return shortsGridMode && !feedItems.isEmpty();
    }

    public boolean isShortsGridHeaderPosition(int position) {
        return hasShortsGridHeader() && position == 0;
    }

    @Override
    public int getItemViewType(int position) {
        if (isShortsGridHeaderPosition(position)) return TYPE_SHORTS_GRID_HEADER;
        int dataPos = hasShortsGridHeader() ? position - 1 : position;
        FeedItem item = feedItems.get(dataPos);
        if (item instanceof FeedItem.ReelsShelf) return TYPE_REELS_SHELF;
        if (shortsGridMode) return TYPE_REEL_GRID_ITEM;
        return TYPE_VIDEO_CARD;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LayoutInflater inflater = LayoutInflater.from(context);
        if (viewType == TYPE_SHORTS_GRID_HEADER) {
            View view = inflater.inflate(R.layout.item_shorts_grid_header, parent, false);
            return new ShortsGridHeaderViewHolder(view);
        } else if (viewType == TYPE_REELS_SHELF) {
            View view = inflater.inflate(R.layout.item_reels_shelf, parent, false);
            return new ReelsShelfViewHolder(view);
        } else if (viewType == TYPE_REEL_GRID_ITEM) {
            View view = inflater.inflate(R.layout.item_reel, parent, false);
            return new ReelGridViewHolder(view);
        } else {
            View view = inflater.inflate(R.layout.item_video_card, parent, false);
            return new VideoCardViewHolder(view);
        }
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        if (holder instanceof ShortsGridHeaderViewHolder) {
            ((ShortsGridHeaderViewHolder) holder).bind();
            return;
        }
        int dataPos = hasShortsGridHeader() ? position - 1 : position;
        FeedItem item = feedItems.get(dataPos);

        if (holder instanceof ReelsShelfViewHolder) {
            FeedItem.ReelsShelf shelf = (FeedItem.ReelsShelf) item;
            ((ReelsShelfViewHolder) holder).bind(shelf.reels);
        } else if (holder instanceof ReelGridViewHolder) {
            FeedItem.VideoCard videoCard = (FeedItem.VideoCard) item;
            ((ReelGridViewHolder) holder).bind(videoCard.video);
        } else if (holder instanceof VideoCardViewHolder) {
            FeedItem.VideoCard videoCard = (FeedItem.VideoCard) item;
            ((VideoCardViewHolder) holder).bind(videoCard.video);
        }
    }

    @Override
    public int getItemCount() {
        return feedItems.size() + (hasShortsGridHeader() ? 1 : 0);
    }

    // --- Full-width header above the 2-column Shorts grid ---
    class ShortsGridHeaderViewHolder extends RecyclerView.ViewHolder {
        View btnQuickWatch;

        ShortsGridHeaderViewHolder(@NonNull View itemView) {
            super(itemView);
            btnQuickWatch = itemView.findViewById(R.id.btnQuickWatch);
        }

        void bind() {
            if (btnQuickWatch != null) {
                btnQuickWatch.setOnClickListener(v -> {
                    if (listener != null && !feedItems.isEmpty()) {
                        FeedItem first = feedItems.get(0);
                        if (first instanceof FeedItem.VideoCard && ((FeedItem.VideoCard) first).video != null) {
                            listener.onReelClick(Collections.singletonList(((FeedItem.VideoCard) first).video), 0);
                        }
                    }
                });
            }
        }
    }

    // --- 2-column vertical Shorts grid card ---
    class ReelGridViewHolder extends RecyclerView.ViewHolder {
        AppCompatImageView thumbnail;

        ReelGridViewHolder(@NonNull View itemView) {
            super(itemView);
            thumbnail = itemView.findViewById(R.id.reelThumbnail);
        }

        void bind(MediaItem item) {
            if (item == null) return;
            DisplayMetrics dm = context.getResources().getDisplayMetrics();
            int baseWidth = Math.min(dm.widthPixels, dm.heightPixels);
            float density = dm.density;
            int horizontalOverhead = (int) (32 * density); // outer grid padding + card margins
            int colWidth = Math.max(1, (baseWidth - horizontalOverhead) / 2);

            ViewGroup.LayoutParams params = itemView.getLayoutParams();
            params.width = ViewGroup.LayoutParams.MATCH_PARENT;
            params.height = (int) (colWidth * 1.6f);
            itemView.setLayoutParams(params);

            Glide.with(context)
                    .load(item.thumbnailUrl)
                    .centerCrop()
                    .into(thumbnail);

            itemView.setOnClickListener(v -> {
                if (listener != null) {
                    listener.onReelClick(Collections.singletonList(item), 0);
                }
            });
        }
    }

    // --- Horizontal reels ---
    class ReelsShelfViewHolder extends RecyclerView.ViewHolder {
        RecyclerView recyclerReels;
        View btnQuickWatch;

        ReelsShelfViewHolder(@NonNull View itemView) {
            super(itemView);
            recyclerReels = itemView.findViewById(R.id.recyclerReels);
            btnQuickWatch = itemView.findViewById(R.id.btnQuickWatch);
            recyclerReels.setLayoutManager(
                    new LinearLayoutManager(context, LinearLayoutManager.HORIZONTAL, false));
        }

        void bind(List<MediaItem> reels) {
            if (btnQuickWatch != null) {
                btnQuickWatch.setOnClickListener(v -> {
                    if (listener != null && reels != null && !reels.isEmpty()) {
                        listener.onReelClick(reels, 0);
                    }
                });
            }
            recyclerReels.setAdapter(new ReelsAdapter(context, reels, (item, position) -> {
                if (listener != null) listener.onReelClick(reels, position);
            }));
            int adapterPos = getBindingAdapterPosition();
            if (adapterPos != RecyclerView.NO_POSITION && recyclerReels.getLayoutManager() != null) {
                Parcelable saved = shelfScrollStates.get(adapterPos);
                if (saved != null) {
                    recyclerReels.getLayoutManager().onRestoreInstanceState(saved);
                }
            }
        }


    }

    @Override
    public void onViewRecycled(@NonNull RecyclerView.ViewHolder holder) {
        if (holder instanceof ReelsShelfViewHolder) {
            ReelsShelfViewHolder shelfHolder = (ReelsShelfViewHolder) holder;
            int pos = shelfHolder.getBindingAdapterPosition();
            if (pos != RecyclerView.NO_POSITION && shelfHolder.recyclerReels.getLayoutManager() != null) {
                shelfScrollStates.put(pos, shelfHolder.recyclerReels.getLayoutManager().onSaveInstanceState());
            }
        }
        super.onViewRecycled(holder);
    }

    // --- Vertical video card ---
    class VideoCardViewHolder extends RecyclerView.ViewHolder {
        VideoAdapter.VideoViewHolder innerViewHolder;

        VideoCardViewHolder(@NonNull View itemView) {
            super(itemView);
            innerViewHolder = new VideoAdapter.VideoViewHolder(itemView);
        }

        void bind(MediaItem video) {
            VideoAdapter.bindCard(context, innerViewHolder, video, v -> {
                if (listener != null) listener.onVideoClick(video);
            });
        }
    }
}
