
package com.anis.android.watch.reelviewer;

import android.os.Handler;
import android.os.Looper;
import android.webkit.JavascriptInterface;

public class ReelBridgeInterface {
    private ReelWebViewListener listener;
    private Handler mainHandler = new Handler(Looper.getMainLooper());

    public ReelBridgeInterface(ReelWebViewListener listener) {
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
    public void sendError(final int error) {
        mainHandler.post(() -> {
            if (listener != null) listener.onError(error);
        });
    }


}