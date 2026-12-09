package com.miqu.android.recitation.ui.more;

import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.GridLayoutManager;

import com.miqu.android.recitation.data.VideoRepository;
import com.miqu.android.recitation.databinding.FragmentSpecialBinding;
import com.miqu.android.recitation.model.VideoEntry;

import java.util.List;

public class SpecialFragment extends Fragment {

    private FragmentSpecialBinding binding;

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        binding = FragmentSpecialBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        VideoRepository videoRepository = new VideoRepository(requireContext());
        List<VideoEntry> videos = videoRepository.getVideos();
        VideoAdapter adapter = new VideoAdapter(video -> {
            int idx = videos.indexOf(video);
            Intent reelIntent = new Intent(requireContext(), VideoReelActivity.class);
            reelIntent.putExtra(VideoReelActivity.EXTRA_START_INDEX, Math.max(0, idx));
            startActivity(reelIntent);
        });
        binding.recyclerViewVideos.setLayoutManager(new GridLayoutManager(requireContext(), 2));
        binding.recyclerViewVideos.setAdapter(adapter);
        adapter.submitList(videos);
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }
}
