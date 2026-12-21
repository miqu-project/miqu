package com.anis.android.watch.offline;

import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.annotation.OptIn;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.MergingMediaSource;
import androidx.media3.exoplayer.source.ProgressiveMediaSource;
import androidx.media3.ui.PlayerView;

import com.anis.android.watch.R;

import java.io.File;

@OptIn(markerClass = UnstableApi.class)
public class OfflinePlayerActivity extends AppCompatActivity {

    public static final String EXTRA_VIDEO_ID = "video_id";

    private ExoPlayer player;
    private PlayerView playerView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_offline_player);

        WindowInsetsControllerCompat insetsController =
                WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        if (insetsController != null) {
            insetsController.hide(WindowInsetsCompat.Type.statusBars() | WindowInsetsCompat.Type.navigationBars());
            insetsController.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        }

        findViewById(R.id.offline_back_button).setOnClickListener(v -> finish());
        playerView = findViewById(R.id.offline_player_view);

        String videoId = getIntent().getStringExtra(EXTRA_VIDEO_ID);
        if (videoId == null || videoId.isEmpty()) {
            finish();
            return;
        }

        OfflineItem item = OfflineManager.getInstance(this).getItem(videoId);
        if (item == null || !item.isPlayableOffline()) {
            Toast.makeText(this, "Offline file unavailable.", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        if (item.isAudioOnly || !item.hasVideoFile()) {
            View badge = findViewById(R.id.offline_audio_badge);
            badge.setVisibility(View.VISIBLE);
            TextView audioTitle = findViewById(R.id.offline_audio_title);
            audioTitle.setText(item.title);
        }

        AudioAttributes audioAttributes = new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build();
        player = new ExoPlayer.Builder(this)
                .setAudioAttributes(audioAttributes, true)
                .build();
        playerView.setPlayer(player);

        DefaultDataSource.Factory dsFactory = new DefaultDataSource.Factory(this);
        ProgressiveMediaSource.Factory progFactory = new ProgressiveMediaSource.Factory(dsFactory);

        MediaSource source;
        if (item.hasVideoFile() && item.hasAudioFile()) {
            MediaSource videoSource = progFactory.createMediaSource(
                    MediaItem.fromUri(Uri.fromFile(new File(item.videoFilePath))));
            MediaSource audioSource = progFactory.createMediaSource(
                    MediaItem.fromUri(Uri.fromFile(new File(item.audioFilePath))));
            source = new MergingMediaSource(videoSource, audioSource);
        } else if (item.hasVideoFile()) {
            source = progFactory.createMediaSource(
                    MediaItem.fromUri(Uri.fromFile(new File(item.videoFilePath))));
        } else {
            source = progFactory.createMediaSource(
                    MediaItem.fromUri(Uri.fromFile(new File(item.audioFilePath))));
        }

        player.setMediaSource(source);
        player.prepare();
        player.setPlayWhenReady(true);
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (player != null) {
            player.pause();
        }
    }

    @Override
    protected void onDestroy() {
        if (playerView != null) playerView.setPlayer(null);
        if (player != null) {
            player.release();
            player = null;
        }
        super.onDestroy();
    }
}
