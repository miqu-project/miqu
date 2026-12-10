package com.anis.android.watch.home.adapter;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.appcompat.widget.AppCompatImageView;
import androidx.recyclerview.widget.RecyclerView;

import com.anis.android.watch.R;
import com.anis.android.watch.home.model.MediaItem;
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

        // Size each card to ~45% of screen width so 2 columns fit with a peek of the next card
        int screenWidth = context.getResources().getDisplayMetrics().widthPixels;
        int cardWidth = (int) (screenWidth * 0.45f);
        ViewGroup.LayoutParams params = holder.itemView.getLayoutParams();
        params.width = cardWidth;
        params.height = (int) (cardWidth * 1.65f);
        holder.itemView.setLayoutParams(params);

        Glide.with(context)
                .load(item.thumbnailUrl)
                .centerCrop()
                .into(holder.thumbnail);

        holder.itemView.setOnClickListener(v -> listener.onItemClick(item, position));
    }


    @Override
    public int getItemCount() {
        return reels.size();
    }

    static class ReelViewHolder extends RecyclerView.ViewHolder {
        AppCompatImageView thumbnail;
        ReelViewHolder(@NonNull View itemView) {
            super(itemView);
            thumbnail = itemView.findViewById(R.id.reelThumbnail);
        }
    }
}
