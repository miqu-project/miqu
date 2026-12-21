package com.anis.android.watch.iframeplayer;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;

public class CustomWebView extends WebView {

    private boolean isBackgroundPlaybackEnabled;
    private boolean isInteractable;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    public CustomWebView(Context context) {
        super(context);
        init();
    }

    public CustomWebView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        if(isInteractable){
            setFocusable(true);
            setClickable(true);
            setLongClickable(true);
            setFocusableInTouchMode(true);
            setHapticFeedbackEnabled(true);
        } else {
            setFocusable(false);
            setClickable(false);
            setLongClickable(false);
            setFocusableInTouchMode(false);
            setHapticFeedbackEnabled(false);
        }


        WebSettings settings = getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);

        setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                if (request == null || !request.isForMainFrame()) {
                    return false;
                }
                Uri uri = request.getUrl();
                if (uri == null) {
                    return false;
                }
                String scheme = uri.getScheme();
                if ("about".equalsIgnoreCase(scheme) || "data".equalsIgnoreCase(scheme)) {
                    return false;
                }
                String host = uri.getHost() != null ? uri.getHost().toLowerCase() : "";
                String pkgHost = view.getContext().getPackageName().toLowerCase();
                if (host.equals(pkgHost)
                        || (host.contains("youtube.com") && uri.getPath() != null && uri.getPath().startsWith("/embed"))
                        || (host.contains("youtube-nocookie.com") && uri.getPath() != null && uri.getPath().startsWith("/embed"))) {
                    return false;
                }
                try {
                    Intent intent = new Intent(Intent.ACTION_VIEW, uri);
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    view.getContext().startActivity(intent);
                    return true;
                } catch (Exception ignored) {
                    return false;
                }
            }
        });
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!isInteractable) {
            return false;
        }
        return super.onTouchEvent(event);
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        if (isBackgroundPlaybackEnabled && (visibility == View.GONE || visibility == View.INVISIBLE)) {
            return;
        }
        super.onWindowVisibilityChanged(visibility);
    }

    private void runJavascript(final String script) {
        mainHandler.post(() -> evaluateJavascript(script, null));
    }

    public void playVideo() {
        runJavascript("playVideo();");
    }

    public void pauseVideo() {
        runJavascript("pauseVideo();");
    }

    public void seekTo(double seconds) {
        runJavascript("seekTo(" + seconds + ");");
    }

    public void loadVideo(String videoId, double startSeconds) {
        runJavascript("loadVideo('" + videoId + "', " + startSeconds + ");");
    }

    public void cueVideo(String videoId, double startSeconds) {
        runJavascript("cueVideo('" + videoId + "', " + startSeconds + ");");
    }

    public void mute() {
        runJavascript("mute();");
    }

    public void unMute() {
        runJavascript("unMute();");
    }

    public void setVolume(int volumePercent) {
        runJavascript("setVolume(" + volumePercent + ");");
    }

    public void setPlaybackRate(double rate) {
        runJavascript("setPlaybackRate(" + rate + ");");
    }

    public void nextVideo() {
        runJavascript("nextVideo();");
    }

    public void previousVideo() {
        runJavascript("previousVideo();");
    }
    public void requestAvailableQualities() {
        runJavascript("requestAvailableQualities();");
    }


    public void setLoop(boolean loop) {
        runJavascript("setLoop(" + loop + ");");
    }

    public void setShuffle(boolean shuffle) {
        runJavascript("setShuffle(" + shuffle + ");");
    }

    public void setPlaybackQuality(String quality) {
        runJavascript("setPlaybackQuality(" + JSONObject.quote(quality) + ");");
    }

    public void setBackGroundPlayback(boolean isBackgroundPlaybackEnabled) {
        this.isBackgroundPlaybackEnabled = isBackgroundPlaybackEnabled;
    }

    public void setWebviewInteraction(boolean isInteractable){
        this.isInteractable = isInteractable;
    }

}
