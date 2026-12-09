package com.miqu.android.recitation.ui.more;

import android.os.Bundle;
import android.widget.FrameLayout;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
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

        ViewCompat.setOnApplyWindowInsetsListener(binding.btnBack, (v, insets) -> {
            Insets statusBars = insets.getInsets(WindowInsetsCompat.Type.statusBars());
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) v.getLayoutParams();
            lp.topMargin = statusBars.top + (int) (12 * getResources().getDisplayMetrics().density);
            v.setLayoutParams(lp);
            return insets;
        });

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                finish();
            }
        });

        binding.btnBack.setOnClickListener(v -> finish());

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
    protected void onDestroy() {
        if (adapter != null) {
            adapter.releaseAll();
        }
        super.onDestroy();
    }
}
