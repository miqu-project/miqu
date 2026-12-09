package com.miqu.android.recitation.ui.more;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.miqu.android.recitation.data.VideoRepository;
import com.miqu.android.recitation.databinding.ActivitySpecialRecitationsBinding;

public class SpecialRecitationsActivity extends AppCompatActivity {

    private ActivitySpecialRecitationsBinding binding;
    private VideoRepository videoRepository;
    private VideoAdapter adapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        binding = ActivitySpecialRecitationsBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        ViewCompat.setOnApplyWindowInsetsListener(binding.appBarLayout, (v, insets) -> {
            Insets statusBars = insets.getInsets(WindowInsetsCompat.Type.statusBars());
            v.setPadding(v.getPaddingLeft(), statusBars.top, v.getPaddingRight(), v.getPaddingBottom());
            return insets;
        });

        ViewCompat.setOnApplyWindowInsetsListener(binding.recyclerViewVideos, (v, insets) -> {
            Insets navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars());
            v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(), navBars.bottom + 24);
            return insets;
        });

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                finish();
            }
        });

        binding.toolbar.setNavigationOnClickListener(v -> finish());

        videoRepository = new VideoRepository(this);
        java.util.List<com.miqu.android.recitation.model.VideoEntry> videos = videoRepository.getVideos();
        adapter = new VideoAdapter(video -> {
            int idx = videos.indexOf(video);
            Intent reelIntent = new Intent(this, VideoReelActivity.class);
            reelIntent.putExtra(VideoReelActivity.EXTRA_START_INDEX, Math.max(0, idx));
            startActivity(reelIntent);
        });

        binding.recyclerViewVideos.setLayoutManager(new LinearLayoutManager(this));
        binding.recyclerViewVideos.setAdapter(adapter);
        adapter.submitList(videos);
    }
}
