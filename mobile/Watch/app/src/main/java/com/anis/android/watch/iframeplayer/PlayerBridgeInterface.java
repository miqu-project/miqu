package com.anis.android.watch.iframeplayer;

import android.os.Handler;
import android.webkit.JavascriptInterface;
import android.os.Looper;

public class PlayerBridgeInterface {
    private PlayerListener listener;
    private Handler mainHandler = new Handler(Looper.getMainLooper());

    public PlayerBridgeInterface(PlayerListener listener) {
        this.listener = listener;
    }

    @JavascriptInterface
    public void sendYouTubeIFrameAPIReady() {
        // Could be used to signal API ready if needed
    }

    @JavascriptInterface
    public void sendReady() {
        mainHandler.post(() -> {
            if (listener != null) listener.onReady();
        });
    }

    @JavascriptInterface
    public void sendStateChange(final String state) {
        mainHandler.post(() -> {
            if (listener != null) listener.onStateChange(state);
        });
    }

    @JavascriptInterface
    public void sendPlaybackQualityChange(final String quality) {
        mainHandler.post(() -> {
            if (listener != null) listener.onPlaybackQualityChange(quality);
        });
    }

    @JavascriptInterface
    public void sendPlaybackRateChange(final float rate) {
        mainHandler.post(() -> {
            if (listener != null) listener.onPlaybackRateChange(rate);
        });
    }

    @JavascriptInterface
    public void sendError(final int error) {
        mainHandler.post(() -> {
            if (listener != null) listener.onError(error);
        });
    }

    @JavascriptInterface
    public void sendApiChange() {
        mainHandler.post(() -> {
            if (listener != null) listener.onApiChange();
        });
    }

    @JavascriptInterface
    public void sendVideoDuration(final double duration) {
        mainHandler.post(() -> {
            if (listener != null) listener.onVideoDuration(duration);
        });
    }

    @JavascriptInterface
    public void sendVideoCurrentTime(final double currentTime) {
        mainHandler.post(() -> {
            if (listener != null) listener.onVideoCurrentTime(currentTime);
        });
    }

    @JavascriptInterface
    public void sendVideoLoadedFraction(final double fraction) {
        mainHandler.post(() -> {
            if (listener != null) listener.onVideoLoadedFraction(fraction);
        });
    }

    @JavascriptInterface
    public void sendVideoId(final String videoId) {
        mainHandler.post(() -> {
            if (listener != null) listener.onVideoId(videoId);
        });
    }
    @JavascriptInterface
    public void sendVideoQuality(String quality) {
        mainHandler.post(() -> {
            if (listener != null) listener.onVideoQuality(quality);
        });
    }
}
