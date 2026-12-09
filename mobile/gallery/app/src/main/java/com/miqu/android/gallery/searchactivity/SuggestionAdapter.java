package com.miqu.android.gallery.searchactivity;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.appcompat.widget.AppCompatImageView;
import androidx.appcompat.widget.AppCompatTextView;
import androidx.recyclerview.widget.RecyclerView;

import com.miqu.android.gallery.R;
import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;

import java.util.ArrayList;
import java.util.List;

public class SuggestionAdapter
        extends RecyclerView.Adapter<SuggestionAdapter.Holder> {

    public interface OnSuggestionClickListener {
        void onSuggestionClick(Object suggestion);
    }

    private final Context context;
    private final List<Object> items = new ArrayList<>();
    private OnSuggestionClickListener listener;

    public SuggestionAdapter(Context context) {
        this.context = context;
    }

    public void submitList(List<Object> newItems) {
        items.clear();
        items.addAll(newItems);
        notifyDataSetChanged();
    }

    public void setOnSuggestionClickListener(OnSuggestionClickListener l) {
        this.listener = l;
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {

        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_suggestion, parent, false);

        return new Holder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {

        Object item = items.get(position);

        if (item instanceof SuggestionAlbumItem) {

            SuggestionAlbumItem album = (SuggestionAlbumItem) item;

            holder.title.setText(album.albumName);
            holder.subtitle.setText(album.itemCount + " items");

            holder.indicator.setVisibility(View.GONE);
            Glide.with(holder.icon)
                    .load(((SuggestionAlbumItem) item).coverUri)
                    .diskCacheStrategy(DiskCacheStrategy.ALL)
                    .skipMemoryCache(false)
                    .placeholder(R.drawable.ic_folder)
                    .centerCrop()
                    .into(holder.icon);

        }

        else if (item instanceof SuggestionMediaItem) {

            SuggestionMediaItem media = (SuggestionMediaItem) item;

            holder.title.setText(media.fileName);
            holder.subtitle.setText(media.albumName);

            Glide.with(holder.icon)
                    .load(media.mediaUri)
                    .diskCacheStrategy(DiskCacheStrategy.ALL)
                    .skipMemoryCache(false)
                    .placeholder(
                            media.type == SuggestionMediaItem.TYPE_VIDEO
                                    ? R.drawable.ic_video
                                    : R.drawable.ic_photo
                    )
                    .centerCrop()
                    .into(holder.icon);






            if (media.type == SuggestionMediaItem.TYPE_VIDEO) {
                holder.indicator.setVisibility(View.VISIBLE);

            } else {
                holder.indicator.setVisibility(View.GONE);
            }
        }

        holder.itemView.setOnClickListener(v -> {
            if (listener != null) listener.onSuggestionClick(item);
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class Holder extends RecyclerView.ViewHolder {

       AppCompatImageView icon;
        AppCompatImageView indicator;
        AppCompatTextView  title, subtitle;

        Holder(@NonNull View itemView) {
            super(itemView);

            icon = itemView.findViewById(R.id.icon);
            title = itemView.findViewById(R.id.title);
            subtitle = itemView.findViewById(R.id.subtitle);
            indicator = itemView.findViewById(R.id.indicator);
        }
    }
}