package com.miqu.android.gallery.galleryview;

import androidx.recyclerview.widget.DiffUtil;

import java.util.List;

public class GalleryDiffCallback extends DiffUtil.Callback {

    private final List<GalleryListItem> oldList;
    private final List<GalleryListItem> newList;

    public GalleryDiffCallback(List<GalleryListItem> oldList, List<GalleryListItem> newList) {
        this.oldList = oldList;
        this.newList = newList;
    }

    @Override
    public int getOldListSize() { return oldList.size(); }

    @Override
    public int getNewListSize() { return newList.size(); }

    @Override
    public boolean areItemsTheSame(int oldPos, int newPos) {
        GalleryListItem o = oldList.get(oldPos);
        GalleryListItem n = newList.get(newPos);

        if (o.type != n.type) return false;

        if (o.isMedia() && n.isMedia()) {
            // FIXED: Blazing fast primitive ID comparison
            return o.media.id == n.media.id;
        }

        // Headers still compare by title (e.g., "Today", "May 2026")
        return o.title.equals(n.title);
    }

    @Override
    public boolean areContentsTheSame(int oldPos, int newPos) {
        GalleryListItem o = oldList.get(oldPos);
        GalleryListItem n = newList.get(newPos);

        if (o.isMedia() && n.isMedia()) {
            return o.spanSize == n.spanSize &&
                    o.targetHeight == n.targetHeight;
        }

        return true;
    }

    @Override
    public Object getChangePayload(int oldPos, int newPos) {
        return "LAYOUT_CHANGED";
    }
}