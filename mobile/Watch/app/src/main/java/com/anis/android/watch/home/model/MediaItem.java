package com.anis.android.watch.home.model;

import android.os.Parcel;
import android.os.Parcelable;

public class MediaItem implements Parcelable {
    public String id;
    public String title;
    public String thumbnailUrl;
    public String channelName;
    public String duration;
    public String views;
    public String publishedTime;
    public boolean isReel;
    public String channelThumbnail;

    public MediaItem() {}

    protected MediaItem(Parcel in) {
        id = in.readString();
        title = in.readString();
        thumbnailUrl = in.readString();
        channelName = in.readString();
        duration = in.readString();
        views = in.readString();
        publishedTime = in.readString();
        isReel = in.readByte() != 0;
        channelThumbnail = in.readString();
    }

    @Override
    public void writeToParcel(Parcel dest, int flags) {
        dest.writeString(id);
        dest.writeString(title);
        dest.writeString(thumbnailUrl);
        dest.writeString(channelName);
        dest.writeString(duration);
        dest.writeString(views);
        dest.writeString(publishedTime);
        dest.writeByte((byte) (isReel ? 1 : 0));
        dest.writeString(channelThumbnail);
    }

    @Override
    public int describeContents() {
        return 0;
    }

    public static final Creator<MediaItem> CREATOR = new Creator<MediaItem>() {
        @Override
        public MediaItem createFromParcel(Parcel in) {
            return new MediaItem(in);
        }

        @Override
        public MediaItem[] newArray(int size) {
            return new MediaItem[size];
        }
    };
}
