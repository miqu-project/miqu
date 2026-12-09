package com.anis.android.watch.exoplayer;

import android.content.Context;
import android.net.Uri;

import com.google.android.exoplayer2.ExoPlayer;
import com.google.android.exoplayer2.MediaItem;
import com.google.android.exoplayer2.ui.PlayerView;

public class VideoPlayer {
    private ExoPlayer player;
    private final PlayerView playerView;

    public VideoPlayer(Context context, PlayerView playerView) {
        this.playerView = playerView;
        player = new ExoPlayer.Builder(context).build();
        this.playerView.setPlayer(player);
    }

    public void play(String url) {
        MediaItem mediaItem = MediaItem.fromUri(Uri.parse(url));
        player.setMediaItem(mediaItem);
        player.prepare();
        player.play();
    }

    public ExoPlayer getPlayer() {
        return player;
    }

    public void release() {
        if (player != null) {
            player.stop();
            player.release();
            player = null;
        }
    }
}
