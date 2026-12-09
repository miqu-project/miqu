package com.miqu.android.gallery.galleryview;

import androidx.appcompat.widget.AppCompatImageView;

public interface OnMediaClickListener {
    void onMediaClick(GalleryMediaItem item, int adapterPos, int mediaIdx, AppCompatImageView imageView, String transName);
}
