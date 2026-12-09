package com.anis.android.watch.exoplayer;

import android.content.Context;
import android.util.Log;

import com.chaquo.python.PyObject;
import com.chaquo.python.Python;
import com.chaquo.python.android.AndroidPlatform;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class YtDlpExtractor {
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Context context;

    public interface StreamCallback {
        void onStreamFound(List<String> urls);
        void onAllFailed();
    }

    public YtDlpExtractor(Context context) {
        this.context = context;
    }

    public void getPlayableStreamsAndTryAll(String videoId, StreamCallback callback) {
        executor.execute(() -> {
            try {
                if (!Python.isStarted()) {
                    Python.start(new AndroidPlatform(context));
                }

                Python py = Python.getInstance();
                PyObject ytHelper = py.getModule("yt_helper");

                PyObject formats = ytHelper.callAttr("get_playable_streams", videoId);

                if (formats == null || formats.asList().isEmpty()) {
                    Log.e("YtDlpExtractor", "No formats found!");
                    callback.onAllFailed();
                    return;
                }

                List<String> streamUrls = new ArrayList<>();
                for (PyObject f : formats.asList()) {
                    String url = f.get("url") != null ? f.get("url").toString() : null;
                    if (url != null && !url.isEmpty()) {
                        Log.d("YtDLP", "Playable: " + url);
                        streamUrls.add(url);
                    }
                }

                if (streamUrls.isEmpty()) {
                    callback.onAllFailed();
                } else {
                    callback.onStreamFound(streamUrls);
                }

            } catch (Exception e) {
                Log.e("YtDlpExtractor", "Error fetching streams", e);
                callback.onAllFailed();
            }
        });
    }
}
