package com.anis.android.watch.reelviewer;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.anis.android.watch.R;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

public class ReelFragment extends Fragment {

    private static final String ARG_VIDEO_ID = "video_id";
    private String videoId;
    private ReelWebView webView;
    private boolean isPlayerReady = false;
    private boolean isVisibleToUser = false;
    private double lastPosition = 0;

    private static String cachedHTML = null;
    private WebViewPool webViewPool;

    public static ReelFragment newInstance(String videoId) {
        ReelFragment fragment = new ReelFragment();
        Bundle args = new Bundle();
        args.putString(ARG_VIDEO_ID, videoId);
        fragment.setArguments(args);
        return fragment;
    }

    public void setWebViewPool(WebViewPool pool) {
        this.webViewPool = pool;
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (getArguments() != null) {
            videoId = getArguments().getString(ARG_VIDEO_ID);
        }
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_reel, container, false);

        webView = (webViewPool != null) ? webViewPool.acquire() : new ReelWebView(requireContext());
        ((ViewGroup) view.findViewById(R.id.webViewContainer)).addView(webView);

        setupWebView();
        return view;
    }

    private void setupWebView() {
        webView.addJavascriptInterface(new ReelBridgeInterface(new ReelWebViewListener() {
            @Override
            public void onReady() {
                isPlayerReady = true;
                if (webView == null) return;
                if (isVisibleToUser) {
                    webView.playVideo();
                } else {
                    webView.cueVideo(videoId, lastPosition);
                }
            }

            @Override
            public void onError(int errorCode) {
                // Handle errors
            }
        }), "YouTubePlayerBridge");

        String html = loadHTMLFromRawOnce()
                .replace("<<injectedPlayerVars>>", "{"
                        + "'autoplay': " + (isVisibleToUser ? 1 : 0) + ","
                        + "'controls': 1,"
                        + "'rel': 0,"
                        + "'modestbranding': 1,"
                        + "'iv_load_policy': 3,"
                        + "'loop': 0,"
                        + "'disablekb': 1,"
                        + "'fs': 0,"
                        + "'cc_load_policy': 0,"
                        + "'playsinline': 1,"
                        + "'enablejsapi': 1"
                        + "}")
                .replace("<<injectedVideoId>>", "'" + videoId + "'");

        webView.loadDataWithBaseURL(
                "https://" + requireContext().getPackageName(),
                html,
                "text/html",
                "utf-8",
                null
        );
    }

    private String loadHTMLFromRawOnce() {
        if (cachedHTML != null) return cachedHTML;

        try (InputStream is = getResources().openRawResource(R.raw.reel_player);
             java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int read;
            while ((read = is.read(buffer)) != -1) {
                baos.write(buffer, 0, read);
            }
            cachedHTML = baos.toString(StandardCharsets.UTF_8.name());
        } catch (Exception e) {
            e.printStackTrace();
            cachedHTML = "";
        }

        return cachedHTML;
    }

    @Override
    public void onResume() {
        super.onResume();
        setVisibleToUser(true);
    }

    @Override
    public void onPause() {
        setVisibleToUser(false);
        super.onPause();
    }

    @Override
    public void onDestroyView() {
        if (webView != null && webViewPool != null) {
            webViewPool.release(webView);
            webView = null;
        }
        super.onDestroyView();
    }

    public void setVisibleToUser(boolean visible) {
        isVisibleToUser = visible;
        if (isPlayerReady && webView != null) {
            if (visible) webView.playVideo();
            else {
                webView.pauseVideo();
                // Optionally save last playback position via JS bridge
            }
        }
    }
}
