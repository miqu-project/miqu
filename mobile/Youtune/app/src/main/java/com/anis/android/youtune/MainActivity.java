package com.anis.android.youtune;

import android.net.Uri;
import android.os.Bundle;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.exoplayer2.ExoPlayer;
import com.google.android.exoplayer2.MediaItem;
import com.google.android.exoplayer2.ui.PlayerView;

public class MainActivity extends AppCompatActivity {

    private PlayerView playerView;
    private ExoPlayer player;

    // 🔗 Replace this with your actual ABR (adaptive) stream URL
    private static final String STREAM_URL = "https://rr4---sn-gwpa-niak.googlevideo.com/videoplayback?expire=1761128935&ei=h134aLCnLJyC9fwPgrrNsQo&ip=2409%3A408a%3A849f%3A188c%3A10f8%3A63cb%3Adc27%3Af258&id=o-ACNq-KNsXEZiPyUDrj1NaBvSrM6E0dqlWv9hfaVM0Blj&source=youtube&requiressl=yes&xpc=EgVo2aDSNQ%3D%3D&met=1761107335%2C&mh=dN&mm=31%2C29&mn=sn-gwpa-niak%2Csn-qxaelnek&ms=au%2Crdu&mv=m&mvi=4&pl=45&rms=au%2Cau&initcwndbps=530000&spc=hcYD5Uisqy4anBhqLd7zX7J5V1nSqrveTTL3de6Tyrk5r2TLcgs3kVlnaRgO4mGOAboAbg&svpuc=1&ns=xmdZnbWPhdHr5jjp1SekdWcQ&sabr=1&rqh=1&mt=1761106162&fvip=1&keepalive=yes&fexp=51331020%2C51552689%2C51565115%2C51565681%2C51580968&c=MWEB&n=bLJfGw8fAkIqLmyUN2k&sparams=expire%2Cei%2Cip%2Cid%2Csource%2Crequiressl%2Cxpc%2Cspc%2Csvpuc%2Cns%2Csabr%2Crqh&sig=AJfQdSswRQIgIW9ghocYVzWOIvKNyNX-40dl73GmsSTvaszJBCGrovYCIQDMEdRJuqUwnB2uQAqgCemUOYEdsr_m5l2tdS6vmZ4kHg%3D%3D&lsparams=met%2Cmh%2Cmm%2Cmn%2Cms%2Cmv%2Cmvi%2Cpl%2Crms%2Cinitcwndbps&lsig=APaTxxMwRAIgVMqfx-GKgUcrc7YFrxGKl7L30jYh1P-MQR617zTlXxoCIEN0viT0thCymVeQBkBztlqUyI1BKtwFY76v8EYqGniM";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        playerView = findViewById(R.id.player_view);
        initializePlayer();
    }

    private void initializePlayer() {
        player = new ExoPlayer.Builder(this).build();
        playerView.setPlayer(player);

        Uri uri = Uri.parse(STREAM_URL);
        MediaItem mediaItem = MediaItem.fromUri(uri);
        player.setMediaItem(mediaItem);
        player.prepare();
        player.play();
    }

    @Override
    protected void onStop() {
        super.onStop();
        releasePlayer();
    }

    private void releasePlayer() {
        if (player != null) {
            player.release();
            player = null;
        }
    }
}
