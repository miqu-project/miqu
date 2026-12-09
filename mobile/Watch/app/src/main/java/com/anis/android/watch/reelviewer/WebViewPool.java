package com.anis.android.watch.reelviewer;

import android.content.Context;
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
        }
        return webView;
    }

    public void release(ReelWebView webView) {
        if (pool.size() < maxSize) {
            webView.stopLoading();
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
            pool.pollFirst().destroy();
        }
    }
}
