package com.anis.android.watch.reelviewer;

import android.content.Context;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.webkit.WebView;

import java.util.ArrayDeque;
import java.util.Deque;

public class WebViewPool {

    private final Deque<ReelWebView> pool = new ArrayDeque<>();
    private final Context context;
    private final int maxSize;

    public WebViewPool(Context context, int maxSize) {
        this.context = context.getApplicationContext();
        this.maxSize = maxSize;
    }

    public ReelWebView acquire() {
        ReelWebView webView = pool.pollFirst();
        if (webView == null) {
            webView = new ReelWebView(context);
        } else {
            detachFromParent(webView);
            webView.onResume();
        }
        return webView;
    }

    public void release(ReelWebView webView) {
        if (webView == null) return;
        detachFromParent(webView);
        webView.removeJavascriptInterface("YouTubePlayerBridge");
        webView.stopLoading();
        webView.onPause();
        if (pool.size() < maxSize) {
            webView.loadUrl("about:blank");
            webView.removeAllViews();
            webView.clearHistory();
            pool.offerLast(webView);
        } else {
            webView.destroy();
        }
    }

    public void releaseAll() {
        while (!pool.isEmpty()) {
            ReelWebView webView = pool.pollFirst();
            if (webView != null) {
                detachFromParent(webView);
                webView.destroy();
            }
        }
    }

    private static void detachFromParent(WebView webView) {
        ViewParent parent = webView.getParent();
        if (parent instanceof ViewGroup) {
            ((ViewGroup) parent).removeView(webView);
        }
    }
}
