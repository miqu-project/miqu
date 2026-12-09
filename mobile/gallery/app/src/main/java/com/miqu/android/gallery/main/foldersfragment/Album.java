package com.miqu.android.gallery.main.foldersfragment;

import android.net.Uri;

public class Album {
    public String id;
    public String name;
    public Uri coverUri;

    public int getItemCount() {
        return itemCount;
    }

    public void setItemCount(int itemCount) {
        this.itemCount = itemCount;
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public Uri getCoverUri() {
        return coverUri;
    }

    public void setCoverUri(Uri coverUri) {
        this.coverUri = coverUri;
    }

    public int itemCount;
    public boolean isSpecial;

    public Album(String id, String name, Uri coverUri, int itemCount,  boolean isSpecial) {
        this.id = id;
        this.name = name;
        this.coverUri = coverUri;
        this.itemCount = itemCount;
        this.isSpecial = isSpecial;
    }

}
