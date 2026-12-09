package com.anis.android.watch.iframeplayer;

public interface PlayerListener {
    void onReady();
    void onStateChange(String newState);
    void onPlaybackQualityChange(String quality);
    void onPlaybackRateChange(float rate);
    void onError(int errorCode);
    void onApiChange();
    void onVideoDuration(double duration);
    void onVideoCurrentTime(double currentTime);
    void onVideoLoadedFraction(double fraction);
    void onVideoId(String videoId);

    void onVideoQuality(String quality);
}
