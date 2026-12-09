package com.miqu.android.gallery.viewers;

import android.util.Log;

import androidx.annotation.NonNull;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.viewpager2.adapter.FragmentStateAdapter;

import com.miqu.android.gallery.galleryview.GalleryMediaItem;

import java.util.List;

public class MediaPagerAdapter extends FragmentStateAdapter {

    private static final String TAG = "MediaPagerAdapter";
    private final List<GalleryMediaItem> mediaList;
    private final String albumId;

    public MediaPagerAdapter(@NonNull FragmentActivity fragmentActivity,
                             List<GalleryMediaItem> mediaList,
                             String albumId) {
        super(fragmentActivity);
        this.mediaList = mediaList;
        this.albumId = albumId;
        Log.d(TAG, "Adapter initialized with albumId: " + albumId + " and list size: " + mediaList.size());
    }

    @Override
    @NonNull
    public Fragment createFragment(int position) {
        GalleryMediaItem item = mediaList.get(position);
        Log.d(TAG, "createFragment: Instantiating fragment for position " + position + " | isVideo: " + item.isVideo + " | MediaID: " + item.id);

        if (item.isVideo) {
            return VideoViewerFragment.newInstance(position, albumId);
        } else {
            return PhotoViewerFragment.newInstance(position, albumId);
        }
    }

    @Override
    public int getItemCount() {
        return mediaList.size();
    }

    @Override
    public long getItemId(int position) {
        long id = mediaList.get(position).id;
        Log.v(TAG, "getItemId: position " + position + " -> ID " + id);
        return id;
    }

    @Override
    public boolean containsItem(long itemId) {
        for (GalleryMediaItem item : mediaList) {
            if (item.id == itemId) {
                Log.v(TAG, "containsItem: Checking for ID " + itemId + " -> Found");
                return true;
            }
        }
        Log.v(TAG, "containsItem: Checking for ID " + itemId + " -> Not Found");
        return false;
    }
}