package com.miqu.android.recitation.ui.more;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.util.SparseArray;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.miqu.android.recitation.databinding.ItemVideoReelBinding;
import com.miqu.android.recitation.model.VideoEntry;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class VideoReelAdapter extends RecyclerView.Adapter<VideoReelAdapter.ReelViewHolder> {

    private final List<VideoEntry> videos;
    private final SparseArray<ReelViewHolder> activeHolders = new SparseArray<>();
    private int activePosition;

    public VideoReelAdapter(List<VideoEntry> videos, int initialPosition) {
        this.videos = videos;
        this.activePosition = Math.max(0, initialPosition);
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
        int index = activeHolders.indexOfValue(holder);
        if (index >= 0) {
            activeHolders.removeAt(index);
        }
        holder.pauseVideo();
        super.onViewRecycled(holder);
    }

    @Override
    public int getItemCount() {
        return videos.size();
    }

    public void setActivePosition(int position) {
        if (position == activePosition) {
            return;
        }
        ReelViewHolder previous = activeHolders.get(activePosition);
        if (previous != null) {
            previous.pauseVideo();
        }
        activePosition = position;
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
        private String loadedVideoId;
        private boolean loadedWithAutoplay;

        @SuppressLint("SetJavaScriptEnabled")
        ReelViewHolder(ItemVideoReelBinding binding) {
            super(binding.getRoot());
            this.binding = binding;

            WebSettings settings = binding.youtubeWebView.getSettings();
            settings.setJavaScriptEnabled(true);
            settings.setDomStorageEnabled(true);
            settings.setMediaPlaybackRequiresUserGesture(false);
            settings.setLoadsImagesAutomatically(true);
            binding.youtubeWebView.setBackgroundColor(Color.BLACK);
            binding.youtubeWebView.setWebChromeClient(new WebChromeClient());
            binding.youtubeWebView.setWebViewClient(new WebViewClient() {
                @Override
                public void onPageFinished(WebView view, String url) {
                    binding.loadingIndicator.setVisibility(View.GONE);
                }
            });
        }

        void bind(VideoEntry video, boolean isActive) {
            binding.videoTitle.setText(video.title);
            binding.videoDesc.setText(video.desc);

            binding.btnOpenExternal.setOnClickListener(v -> {
                Intent webIntent = new Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("https://www.youtube.com/watch?v=" + video.id));
                v.getContext().startActivity(webIntent);
            });

            if (!video.id.equals(loadedVideoId) || (isActive && !loadedWithAutoplay)) {
                loadIframe(video.id, isActive);
            } else if (isActive) {
                resumeVideo();
            } else {
                pauseVideo();
            }
        }

        void playVideo() {
            if (loadedVideoId == null) {
                return;
            }
            binding.youtubeWebView.onResume();
            if (!loadedWithAutoplay) {
                loadIframe(loadedVideoId, true);
            } else {
                sendPlayerCommand("playVideo");
            }
        }

        void resumeVideo() {
            binding.youtubeWebView.onResume();
        }

        void pauseVideo() {
            sendPlayerCommand("pauseVideo");
            binding.youtubeWebView.onPause();
        }

        void destroy() {
            binding.youtubeWebView.loadUrl("about:blank");
            binding.youtubeWebView.destroy();
        }

        private void loadIframe(String videoId, boolean autoplay) {
            loadedVideoId = videoId;
            loadedWithAutoplay = autoplay;
            binding.loadingIndicator.setVisibility(View.VISIBLE);
            binding.youtubeWebView.onResume();

            String safeId = videoId.replaceAll("[^a-zA-Z0-9_-]", "");
            String appOrigin = "https://" + binding.getRoot().getContext().getPackageName();
            String embedUrl = "https://www.youtube.com/embed/" + safeId
                    + "?autoplay=" + (autoplay ? 1 : 0)
                    + "&playsinline=1&rel=0&modestbranding=1"
                    + "&origin=" + Uri.encode(appOrigin);

            Map<String, String> headers = new HashMap<>();
            headers.put("Referer", appOrigin + "/");
            binding.youtubeWebView.loadUrl(embedUrl, headers);
        }

        private void sendPlayerCommand(String func) {
            String js = "playVideo".equals(func)
                    ? "var v=document.querySelector('video');if(v)v.play();"
                    : "var v=document.querySelector('video');if(v)v.pause();";
            binding.youtubeWebView.evaluateJavascript(js, null);
        }
    }
}
