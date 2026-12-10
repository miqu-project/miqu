package com.anis.android.watch.reelviewer;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.view.View;
import android.webkit.WebSettings;
import android.webkit.WebView;

public class ReelWebView extends WebView {

    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    public ReelWebView(Context context) {
        super(context);
        init();
    }

    public ReelWebView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        WebSettings settings = getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        setLayerType(View.LAYER_TYPE_HARDWARE, null);
        settings.setSaveFormData(false);
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
    }
//    private void init() {
//        WebSettings settings = getSettings();
//
//        // Core features
//        settings.setJavaScriptEnabled(true);
//        settings.setDomStorageEnabled(true);
//        settings.setMediaPlaybackRequiresUserGesture(false);
//        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
//
//        // Optimize performance
//        settings.setCacheMode(WebSettings.LOAD_NO_CACHE); // optional: avoids disk I/O if you reload frequently
//        settings.setUseWideViewPort(false);
//        settings.setLoadWithOverviewMode(false);
//        settings.setAllowFileAccess(false);
//        settings.setAllowContentAccess(false);
//
//        // Rendering
//        setLayerType(View.LAYER_TYPE_HARDWARE, null);
//        setOverScrollMode(OVER_SCROLL_NEVER);
//
//        // Disable unneeded features
//        settings.setSupportZoom(false);
//        settings.setBuiltInZoomControls(false);
//        settings.setDisplayZoomControls(false);
//        settings.setSaveFormData(false);
//
//        // Improve startup time
//        clearHistory();
//        clearCache(true);
//    }


    private void runJavascript(final String script) {
        mainHandler.post(() -> evaluateJavascript(script, null));
    }

    public void playVideo() {
        runJavascript("playVideo();");
    }

    public void pauseVideo() {
        runJavascript("pauseVideo();");
    }

    public void cueVideo(String videoId, double startSeconds) {
        runJavascript("cueVideoById('" + videoId + "', " + startSeconds + ");");
    }

    public void loadVideo(String videoId, double startSeconds) {
        runJavascript("loadVideoById('" + videoId + "', " + startSeconds + ");");
    }
}
