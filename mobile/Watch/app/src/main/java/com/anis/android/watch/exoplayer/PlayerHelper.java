package com.anis.android.watch.exoplayer;

import android.content.Context;
import android.util.Log;

import com.google.android.exoplayer2.ExoPlaybackException;
import com.google.android.exoplayer2.ExoPlayer;
import com.google.android.exoplayer2.MediaItem;
import com.google.android.exoplayer2.PlaybackException;
import com.google.android.exoplayer2.Player;
import com.google.android.exoplayer2.ui.PlayerView;

import java.util.ArrayList;
import java.util.List;

public class PlayerHelper {
    private final Context context;
    private final VideoPlayer videoPlayer;
    private final YtDlpExtractor ytDlpExtractor;
    private final NewPipeExtractorHelper newPipeExtractorHelper;
    private final ManualExtractor manualExtractor;

    private final List<String> streamUrls = new ArrayList<>();
    private int currentStreamIndex = 0;

    public PlayerHelper(Context context, PlayerView playerView) {
        this.context = context;
        this.videoPlayer = new VideoPlayer(context, playerView);
        this.ytDlpExtractor = new YtDlpExtractor(context);
        this.newPipeExtractorHelper = new NewPipeExtractorHelper(context);
        this.manualExtractor = new ManualExtractor();
    }

    // ------------------- YT-DLP -------------------
    public void playWithYtDlp(String videoId) {
        streamUrls.clear();
        currentStreamIndex = 0;

        ytDlpExtractor.getPlayableStreamsAndTryAll(videoId, new YtDlpExtractor.StreamCallback() {
            @Override
            public void onStreamFound(List<String> urls) {
                streamUrls.addAll(urls);
                playCurrentStream();
            }

            @Override
            public void onAllFailed() {
                Log.e("PlayerHelper", "All YT-DLP streams failed!");
            }
        });
    }

    // ------------------- NEWPIPE -------------------
    public void playWithNewPipe(String videoId) {
        streamUrls.clear();
        currentStreamIndex = 0;

        newPipeExtractorHelper.getPlayableStreamsAndTryAll(videoId, new NewPipeExtractorHelper.StreamCallback() {
            @Override
            public void onStreamFound(List<String> urls) {
                streamUrls.addAll(urls);
                playCurrentStream();
            }

            @Override
            public void onAllFailed() {
                Log.e("PlayerHelper", "All NewPipe streams failed!");
            }
        });
    }

    // ------------------- MANUAL -------------------
    public void playManual(String url) {
        String extractedUrl = manualExtractor.extract(url);
        videoPlayer.play(extractedUrl);
    }

    // ------------------- Common retry logic -------------------
    private void playCurrentStream() {
        if (streamUrls.isEmpty()) {
            Log.e("PlayerHelper", "No stream URLs available.");
            return;
        }

        if (currentStreamIndex >= streamUrls.size()) {
            Log.e("PlayerHelper", "All streams failed to play.");
            return;
        }

        String url = streamUrls.get(currentStreamIndex);
        Log.d("PlayerHelper", "Trying stream " + (currentStreamIndex + 1) + "/" + streamUrls.size() + ": " + url);

        ExoPlayer player = videoPlayer.getPlayer();
        player.setMediaItem(MediaItem.fromUri(url));
        player.prepare();
        player.play();

        player.addListener(new Player.Listener() {
            @Override
            public void onPlayerError(PlaybackException error) {
                Log.e("PlayerHelper", "Stream failed: " + error.getMessage());
                currentStreamIndex++;
                if (currentStreamIndex < streamUrls.size()) {
                    playCurrentStream();
                } else {
                    Log.e("PlayerHelper", "No more fallback streams available.");
                }
            }
        });

    }

    public void release() {
        videoPlayer.release();
    }
}
