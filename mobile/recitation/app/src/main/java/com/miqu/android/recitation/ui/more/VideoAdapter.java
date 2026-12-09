package com.miqu.android.recitation.ui.more;

import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.miqu.android.recitation.databinding.ItemVideoBinding;
import com.miqu.android.recitation.model.VideoEntry;

import java.util.Collections;
import java.util.List;

public class VideoAdapter extends RecyclerView.Adapter<VideoAdapter.VideoViewHolder> {

    public interface OnVideoClickListener {
        void onVideoClick(VideoEntry video);
    }

    private final OnVideoClickListener onVideoClick;
    private List<VideoEntry> videos = Collections.emptyList();

    public VideoAdapter(OnVideoClickListener onVideoClick) {
        this.onVideoClick = onVideoClick;
    }

    public void submitList(List<VideoEntry> newList) {
        this.videos = newList != null ? newList : Collections.emptyList();
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public VideoViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ItemVideoBinding binding = ItemVideoBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false);
        return new VideoViewHolder(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull VideoViewHolder holder, int position) {
        holder.bind(videos.get(position));
    }

    @Override
    public int getItemCount() {
        return videos.size();
    }

    public class VideoViewHolder extends RecyclerView.ViewHolder {
        private final ItemVideoBinding binding;

        public VideoViewHolder(ItemVideoBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        public void bind(VideoEntry video) {
            binding.textVideoTitle.setText(video.title);
            binding.textVideoDesc.setText(video.desc);

            binding.getRoot().setOnClickListener(v -> onVideoClick.onVideoClick(video));
        }
    }
}
