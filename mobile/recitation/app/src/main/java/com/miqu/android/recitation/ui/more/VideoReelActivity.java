package com.miqu.android.recitation.ui.more;

import android.os.Bundle;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.viewpager2.widget.ViewPager2;

import com.miqu.android.recitation.data.VideoRepository;
import com.miqu.android.recitation.databinding.ActivityVideoReelBinding;
import com.miqu.android.recitation.model.VideoEntry;

import java.util.List;

public class VideoReelActivity extends AppCompatActivity {

    public static final String EXTRA_START_INDEX = "extra_start_index";

    private ActivityVideoReelBinding binding;
    private VideoReelAdapter adapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        binding = ActivityVideoReelBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        hideSystemBars();

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                finish();
            }
        });

        List<VideoEntry> videos = new VideoRepository(this).getVideos();
        int startIdx = Math.max(0, getIntent().getIntExtra(EXTRA_START_INDEX, 0));
        if (startIdx >= videos.size()) {
            startIdx = 0;
        }

        adapter = new VideoReelAdapter(videos, startIdx);
        binding.viewPagerReels.setAdapter(adapter);
        binding.viewPagerReels.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageSelected(int position) {
                adapter.setActivePosition(position);
            }
        });

        if (startIdx > 0) {
            binding.viewPagerReels.setCurrentItem(startIdx, false);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (adapter != null) {
            adapter.pauseAll();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (adapter != null) {
            adapter.resumeActive();
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            hideSystemBars();
        }
    }

    private void hideSystemBars() {
        WindowInsetsControllerCompat controller =
                new WindowInsetsControllerCompat(getWindow(), getWindow().getDecorView());
        controller.setSystemBarsBehavior(
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        controller.setAppearanceLightStatusBars(false);
        controller.setAppearanceLightNavigationBars(false);
        controller.hide(WindowInsetsCompat.Type.systemBars());
    }

    @Override
    protected void onDestroy() {
        if (adapter != null) {
            adapter.releaseAll();
        }
        super.onDestroy();
    }
}
