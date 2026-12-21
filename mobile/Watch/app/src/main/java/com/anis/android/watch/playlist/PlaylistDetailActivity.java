package com.anis.android.watch.playlist;

import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.AppCompatImageButton;
import androidx.appcompat.widget.AppCompatImageView;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.anis.android.watch.R;
import com.bumptech.glide.Glide;
import com.google.android.material.appbar.MaterialToolbar;

import java.util.ArrayList;
import java.util.List;

public class PlaylistDetailActivity extends AppCompatActivity {

    public static final String EXTRA_PLAYLIST_ID = "playlist_id";

    private PlaylistManager playlistManager;
    private String playlistId;
    private VideoListAdapter adapter;
    private View emptyView;
    private RecyclerView recyclerView;
    private MaterialToolbar toolbar;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_playlist_detail);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });

        playlistId = getIntent().getStringExtra(EXTRA_PLAYLIST_ID);
        if (playlistId == null || playlistId.isEmpty()) {
            playlistId = PlaylistManager.WATCH_LATER_ID;
        }

        toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setHomeButtonEnabled(true);
        }

        playlistManager = new PlaylistManager(this);
        recyclerView = findViewById(R.id.recycler_playlist_videos);
        emptyView = findViewById(R.id.empty_playlist_view);

        recyclerView.setLayoutManager(new LinearLayoutManager(this));
        adapter = new VideoListAdapter();
        recyclerView.setAdapter(adapter);

        loadPlaylist();
    }

    private void loadPlaylist() {
        Playlist playlist = playlistManager.getPlaylist(playlistId);
        if (playlist == null) {
            finish();
            return;
        }
        if (getSupportActionBar() != null) {
            getSupportActionBar().setTitle(playlist.name);
        } else {
            toolbar.setTitle(playlist.name);
        }

        adapter.setItems(playlist.items);
        boolean isEmpty = playlist.items.isEmpty();
        emptyView.setVisibility(isEmpty ? View.VISIBLE : View.GONE);
        recyclerView.setVisibility(isEmpty ? View.GONE : View.VISIBLE);
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            getOnBackPressedDispatcher().onBackPressed();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private class VideoListAdapter extends RecyclerView.Adapter<VideoListAdapter.VH> {
        private final List<PlaylistItem> items = new ArrayList<>();

        void setItems(List<PlaylistItem> list) {
            items.clear();
            if (list != null) items.addAll(list);
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_playlist_video, parent, false);
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull VH holder, int position) {
            PlaylistItem item = items.get(position);
            holder.title.setText(item.title.isEmpty() ? item.videoId : item.title);
            holder.channel.setText(item.channelName);
            holder.channel.setVisibility(item.channelName.isEmpty() ? View.GONE : View.VISIBLE);
            String badge = item.isReel
                    ? (item.duration.isEmpty() ? "Short" : ("Short • " + item.duration))
                    : item.duration;
            holder.duration.setText(badge);
            holder.duration.setVisibility(badge.isEmpty() ? View.GONE : View.VISIBLE);

            if (!item.thumbnailUrl.isEmpty()) {
                Glide.with(PlaylistDetailActivity.this).load(item.thumbnailUrl).centerCrop().into(holder.thumb);
            } else {
                holder.thumb.setImageResource(R.drawable.ic_video_placeholder);
            }

            holder.itemView.setOnClickListener(v -> {
                Intent result = new Intent();
                result.putExtra("video_id", item.videoId);
                result.putExtra("title", item.title);
                result.putExtra("thumbnail_url", item.thumbnailUrl);
                result.putExtra("channel_name", item.channelName);
                result.putExtra("channel_thumb", item.channelThumb);
                result.putExtra("duration", item.duration);
                result.putExtra("views", item.views);
                result.putExtra("is_reel", item.isReel);
                setResult(RESULT_OK, result);
                finish();
            });

            holder.removeBtn.setOnClickListener(v -> {
                playlistManager.removeItem(playlistId, item.videoId);
                loadPlaylist();
            });
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        class VH extends RecyclerView.ViewHolder {
            AppCompatImageView thumb;
            TextView title, channel, duration;
            AppCompatImageButton removeBtn;

            VH(@NonNull View itemView) {
                super(itemView);
                thumb = itemView.findViewById(R.id.video_thumb);
                title = itemView.findViewById(R.id.video_title);
                channel = itemView.findViewById(R.id.video_channel);
                duration = itemView.findViewById(R.id.video_duration);
                removeBtn = itemView.findViewById(R.id.video_remove_button);
            }
        }
    }
}
