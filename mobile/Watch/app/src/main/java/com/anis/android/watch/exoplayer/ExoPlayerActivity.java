package com.anis.android.watch.exoplayer;

import android.os.Bundle;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.anis.android.watch.R;
import com.google.android.exoplayer2.ui.PlayerView;

public class ExoPlayerActivity extends AppCompatActivity {

    private PlayerHelper playerHelper;
    private PlayerView playerView;
    private String videoId;
    private String playMode;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_exo_player);
        WindowInsetsControllerCompat controller =
                WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        controller.setSystemBarsBehavior(
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        controller.setAppearanceLightStatusBars(false);
        controller.setAppearanceLightNavigationBars(false);
        controller.hide(WindowInsetsCompat.Type.systemBars());

        playerView = findViewById(R.id.playerView);
        playerHelper = new PlayerHelper(this, playerView);

        videoId = getIntent().getStringExtra("video_id");
        playMode = getIntent().getStringExtra("play_mode");

        if (videoId == null) {
            Toast.makeText(this, "No video ID provided!", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        if (playMode == null) playMode = "ytdlp";

        switch (playMode.toLowerCase()) {
            case "newpipe":
                playerHelper.playWithNewPipe(videoId);
                break;
            case "manual":
                playerHelper.playManual(videoId);
                break;
            default:
                playerHelper.playWithYtDlp(videoId);
                break;
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        playerHelper.release();
    }
}
