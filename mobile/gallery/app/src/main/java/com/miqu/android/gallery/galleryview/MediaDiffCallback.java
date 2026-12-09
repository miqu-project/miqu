package com.miqu.android.gallery.galleryview;

import androidx.recyclerview.widget.DiffUtil;

import java.util.List;

public class MediaDiffCallback extends DiffUtil.Callback {

    private final List<GalleryMediaItem> oldList;
    private final List<GalleryMediaItem> newList;

    public MediaDiffCallback(List<GalleryMediaItem> oldList, List<GalleryMediaItem> newList) {
        this.oldList = oldList;
        this.newList = newList;
    }

    @Override
    public int getOldListSize() {
        return oldList.size();
    }

    @Override
    public int getNewListSize() {
        return newList.size();
    }

    @Override
    public boolean areItemsTheSame(int oldItemPosition, int newItemPosition) {
        // FIXED: Blazing fast primitive ID comparison instead of String URI matching
        return oldList.get(oldItemPosition).id == newList.get(newItemPosition).id;
    }

    @Override
    public boolean areContentsTheSame(int oldItemPosition, int newItemPosition) {
        GalleryMediaItem oldItem = oldList.get(oldItemPosition);
        GalleryMediaItem newItem = newList.get(newItemPosition);

        // FIXED: Compare only the lightweight skeleton primitives
        return oldItem.id == newItem.id
                && oldItem.dateMillis == newItem.dateMillis
                && oldItem.width == newItem.width
                && oldItem.height == newItem.height
                && oldItem.isVideo == newItem.isVideo
                && oldItem.duration == newItem.duration;
    }
}