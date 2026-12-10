package com.miqu.android.recitation.ui.more;

import android.annotation.SuppressLint;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.util.SparseArray;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.miqu.android.recitation.databinding.ItemVideoReelBinding;
import com.miqu.android.recitation.model.VideoEntry;

import java.util.List;

/**
 * Full-screen vertical pager adapter for Special Recitations using the YouTube IFrame API
 * (matching Watch's reel_player bridge for reliable playback, autoplay, and swipe pause/resume).
 */
public class VideoReelAdapter extends RecyclerView.Adapter<VideoReelAdapter.ReelViewHolder> {

    private final List<VideoEntry> videos;
    private final SparseArray<ReelViewHolder> activeHolders = new SparseArray<>();
    private int activePosition;

    public VideoReelAdapter(List<VideoEntry> videos, int initialPosition) {
        this.videos = videos;
        this.activePosition = initialPosition;
    }

    @NonNull
    @Override
    public ReelViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ItemVideoReelBinding binding = ItemVideoReelBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false);
        return new ReelViewHolder(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull ReelViewHolder holder, int position) {
        activeHolders.put(position, holder);
        holder.bind(videos.get(position), position == activePosition);
    }

    @Override
    public void onViewRecycled(@NonNull ReelViewHolder holder) {
        int idx = activeHolders.indexOfValue(holder);
        if (idx >= 0) {
            activeHolders.removeAt(idx);
        }
        holder.pauseVideo();
        super.onViewRecycled(holder);
    }

    @Override
    public int getItemCount() {
        return videos.size();
    }

    public void setActivePosition(int newPosition) {
        if (newPosition == activePosition) {
            return;
        }
        ReelViewHolder previous = activeHolders.get(activePosition);
        if (previous != null) {
            previous.pauseVideo();
        }
        activePosition = newPosition;
        ReelViewHolder current = activeHolders.get(activePosition);
        if (current != null) {
            current.playVideo();
        }
    }

    public void pauseAll() {
        for (int i = 0; i < activeHolders.size(); i++) {
            activeHolders.valueAt(i).pauseVideo();
        }
    }

    public void resumeActive() {
        ReelViewHolder current = activeHolders.get(activePosition);
        if (current != null) {
            current.resumeVideo();
        }
    }

    public void releaseAll() {
        for (int i = 0; i < activeHolders.size(); i++) {
            activeHolders.valueAt(i).destroy();
        }
        activeHolders.clear();
    }

    static class ReelViewHolder extends RecyclerView.ViewHolder {
        private final ItemVideoReelBinding binding;
        private final Handler mainHandler = new Handler(Looper.getMainLooper());
        private String loadedVideoId;
        private boolean isPlayerReady;
        private boolean isActive;

        @SuppressLint("SetJavaScriptEnabled")
        ReelViewHolder(ItemVideoReelBinding binding) {
            super(binding.getRoot());
            this.binding = binding;

            WebSettings settings = binding.youtubeWebView.getSettings();
            settings.setJavaScriptEnabled(true);
            settings.setDomStorageEnabled(true);
            settings.setMediaPlaybackRequiresUserGesture(false);
            settings.setLoadsImagesAutomatically(true);
            settings.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
            binding.youtubeWebView.setBackgroundColor(Color.BLACK);
            binding.youtubeWebView.setWebChromeClient(new WebChromeClient());
            binding.youtubeWebView.setWebViewClient(new WebViewClient());
            binding.youtubeWebView.addJavascriptInterface(new Object() {
                @JavascriptInterface
                public void sendReady() {
                    mainHandler.post(() -> {
                        isPlayerReady = true;
                        binding.loadingIndicator.setVisibility(View.GONE);
                        if (loadedVideoId == null) return;
                        if (isActive) {
                            runJavascript("playVideo();");
                        } else {
                            runJavascript("cueVideoById('" + loadedVideoId + "', 0);");
                        }
                    });
                }

                @JavascriptInterface
                public void sendError(int errorCode) {
                    mainHandler.post(() -> binding.loadingIndicator.setVisibility(View.GONE));
                }
            }, "YouTubePlayerBridge");
        }

        void bind(VideoEntry video, boolean active) {
            this.isActive = active;

            String safeId = video.id != null ? video.id.replaceAll("[^a-zA-Z0-9_-]", "") : "";
            if (!safeId.equals(loadedVideoId)) {
                loadIframe(safeId, active);
            } else if (active) {
                playVideo();
            } else {
                pauseVideo();
            }
        }

        void playVideo() {
            isActive = true;
            binding.youtubeWebView.onResume();
            if (isPlayerReady) {
                runJavascript("playVideo();");
            }
        }

        void resumeVideo() {
            isActive = true;
            binding.youtubeWebView.onResume();
            if (isPlayerReady) {
                runJavascript("playVideo();");
            }
        }

        void pauseVideo() {
            isActive = false;
            if (isPlayerReady) {
                runJavascript("pauseVideo();");
            }
            binding.youtubeWebView.onPause();
        }

        void destroy() {
            isPlayerReady = false;
            binding.youtubeWebView.loadUrl("about:blank");
            binding.youtubeWebView.destroy();
        }

        private void loadIframe(String safeId, boolean autoplay) {
            loadedVideoId = safeId;
            isPlayerReady = false;
            binding.loadingIndicator.setVisibility(View.VISIBLE);
            binding.youtubeWebView.onResume();

            String appOrigin = "https://" + binding.getRoot().getContext().getPackageName();
            String html = "<!DOCTYPE html><html><head>"
                    + "<meta charset=\"UTF-8\">"
                    + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no\">"
                    + "<style>html,body{height:100%;width:100%;margin:0;padding:0;background:#000;overflow:hidden;}</style>"
                    + "<script defer src=\"https://www.youtube.com/iframe_api\"></script>"
                    + "</head><body>"
                    + "<div id=\"youTubePlayerDOM\"></div>"
                    + "<script type=\"text/javascript\">"
                    + "let player;"
                    + "function onYouTubeIframeAPIReady(){"
                    + "if(!window.YouTubePlayerBridge)return;"
                    + "player=new YT.Player('youTubePlayerDOM',{"
                    + "height:'100%',width:'100%',"
                    + "videoId:'" + safeId + "',"
                    + "playerVars:{'autoplay':" + (autoplay ? 1 : 0)
                    + ",'controls':1,'rel':0,'modestbranding':1,'iv_load_policy':3,'playsinline':1,'enablejsapi':1},"
                    + "events:{"
                    + "onReady:function(){window.YouTubePlayerBridge.sendReady();},"
                    + "onError:function(e){window.YouTubePlayerBridge.sendError(e.data);}"
                    + "}"
                    + "});"
                    + "}"
                    + "function pauseVideo(){if(player&&player.pauseVideo)player.pauseVideo();}"
                    + "function playVideo(){if(player&&player.playVideo)player.playVideo();}"
                    + "function cueVideoById(id,s){if(player&&player.cueVideoById)player.cueVideoById(id,s);}"
                    + "</script></body></html>";

            binding.youtubeWebView.loadDataWithBaseURL(
                    appOrigin,
                    html,
                    "text/html",
                    "utf-8",
                    null
            );
        }

        private void runJavascript(String script) {
            mainHandler.post(() -> binding.youtubeWebView.evaluateJavascript(script, null));
        }
    }
}
