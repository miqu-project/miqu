package com.anis.android.watch.offline;

import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.AppCompatImageButton;
import androidx.appcompat.widget.AppCompatImageView;
import androidx.appcompat.widget.PopupMenu;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.anis.android.watch.R;
import com.anis.android.watch.home.homeutils.HomeFeedCache;
import com.bumptech.glide.Glide;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class OfflineActivity extends AppCompatActivity implements OfflineManager.Listener {

    private OfflineManager offlineManager;
    private OfflineAdapter adapter;
    private RecyclerView recyclerView;
    private View emptyView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_offline);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setHomeButtonEnabled(true);
        }

        offlineManager = OfflineManager.getInstance(this);
        recyclerView = findViewById(R.id.recycler_offline);
        emptyView = findViewById(R.id.empty_offline_view);

        recyclerView.setLayoutManager(new LinearLayoutManager(this));
        adapter = new OfflineAdapter();
        recyclerView.setAdapter(adapter);

        refreshList();
    }

    @Override
    protected void onStart() {
        super.onStart();
        offlineManager.addListener(this);
        refreshList();
    }

    @Override
    protected void onStop() {
        offlineManager.removeListener(this);
        super.onStop();
    }

    @Override
    public void onOfflineListChanged() {
        refreshList();
    }

    private void refreshList() {
        List<OfflineItem> items = offlineManager.getItems();
        adapter.setItems(items);
        boolean isEmpty = items.isEmpty();
        emptyView.setVisibility(isEmpty ? View.VISIBLE : View.GONE);
        recyclerView.setVisibility(isEmpty ? View.GONE : View.VISIBLE);
    }

    private void playOffline(OfflineItem item) {
        if (!item.isPlayableOffline()) {
            Toast.makeText(this, "Video is not ready yet.", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent intent = new Intent(this, OfflinePlayerActivity.class);
        intent.putExtra(OfflinePlayerActivity.EXTRA_VIDEO_ID, item.videoId);
        startActivity(intent);
    }

    private void exportVideo(OfflineItem item) {
        Toast.makeText(this, "Exporting video to Movies/Watch...", Toast.LENGTH_SHORT).show();
        offlineManager.exportVideoToStorage(item, new OfflineManager.ExportCallback() {
            @Override
            public void onSuccess(String displayPath) {
                Toast.makeText(OfflineActivity.this, "Saved to " + displayPath, Toast.LENGTH_LONG).show();
            }

            @Override
            public void onError(String message) {
                Toast.makeText(OfflineActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void exportAudio(OfflineItem item) {
        Toast.makeText(this, "Exporting audio to Music/Watch...", Toast.LENGTH_SHORT).show();
        offlineManager.exportAudioToStorage(item, new OfflineManager.ExportCallback() {
            @Override
            public void onSuccess(String displayPath) {
                Toast.makeText(OfflineActivity.this, "Saved to " + displayPath, Toast.LENGTH_LONG).show();
            }

            @Override
            public void onError(String message) {
                Toast.makeText(OfflineActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void retryItem(OfflineItem item) {
        String apiKey = HomeFeedCache.getInnerTubeApiKey();
        org.json.JSONObject ctx = HomeFeedCache.getInnerTubeContext();
        offlineManager.enqueueDownload(
                item.videoId,
                item.title,
                item.channelName,
                item.duration,
                item.thumbnailUrl,
                item.preferredQuality,
                item.isAudioOnly,
                apiKey,
                ctx
        );
    }

    private String formatBytes(long bytes) {
        if (bytes <= 0) return "";
        if (bytes < 1024 * 1024) return String.format(Locale.US, "%.0f KB", bytes / 1024f);
        return String.format(Locale.US, "%.1f MB", bytes / (1024f * 1024f));
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            getOnBackPressedDispatcher().onBackPressed();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private class OfflineAdapter extends RecyclerView.Adapter<OfflineAdapter.VH> {
        private final List<OfflineItem> items = new ArrayList<>();

        void setItems(List<OfflineItem> list) {
            items.clear();
            if (list != null) items.addAll(list);
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_offline_video, parent, false);
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull VH holder, int position) {
            OfflineItem item = items.get(position);
            holder.title.setText(item.title.isEmpty() ? item.videoId : item.title);
            holder.duration.setText(item.duration);
            holder.duration.setVisibility(item.duration.isEmpty() ? View.GONE : View.VISIBLE);

            String sizeText = formatBytes(item.totalBytes > 0 ? item.totalBytes : item.downloadedBytes);
            String meta = item.qualityLabel;
            if (!sizeText.isEmpty()) {
                meta = meta.isEmpty() ? sizeText : meta + " • " + sizeText;
            }
            if (!item.channelName.isEmpty()) {
                meta = meta.isEmpty() ? item.channelName : item.channelName + " • " + meta;
            }
            holder.meta.setText(meta);

            File localThumb = item.localThumbnailPath.isEmpty() ? null : new File(item.localThumbnailPath);
            if (localThumb != null && localThumb.exists()) {
                Glide.with(OfflineActivity.this).load(localThumb).centerCrop().into(holder.thumb);
            } else if (!item.thumbnailUrl.isEmpty()) {
                Glide.with(OfflineActivity.this).load(item.thumbnailUrl).centerCrop().into(holder.thumb);
            } else {
                holder.thumb.setImageResource(R.drawable.ic_video_placeholder);
            }

            if (OfflineItem.STATUS_COMPLETED.equals(item.status)) {
                holder.status.setText("Offline ready");
                holder.progress.setVisibility(View.GONE);
            } else if (OfflineItem.STATUS_FETCHING.equals(item.status)) {
                holder.status.setText("Fetching stream via Nerdy pipe...");
                holder.progress.setVisibility(View.VISIBLE);
                holder.progress.setIndeterminate(true);
            } else if (OfflineItem.STATUS_QUEUED.equals(item.status)) {
                holder.status.setText("Queued...");
                holder.progress.setVisibility(View.VISIBLE);
                holder.progress.setIndeterminate(true);
            } else if (OfflineItem.STATUS_DOWNLOADING.equals(item.status)) {
                int pct = item.getProgressPercent();
                holder.status.setText("Downloading " + pct + "% (" + formatBytes(item.downloadedBytes) + ")");
                holder.progress.setVisibility(View.VISIBLE);
                holder.progress.setIndeterminate(item.totalBytes <= 0);
                holder.progress.setProgressCompat(pct, false);
            } else if (OfflineItem.STATUS_CANCELLED.equals(item.status)) {
                holder.status.setText("Cancelled");
                holder.progress.setVisibility(View.GONE);
            } else {
                holder.status.setText(item.errorMessage.isEmpty() ? "Failed" : item.errorMessage);
                holder.progress.setVisibility(View.GONE);
            }

            holder.itemView.setOnClickListener(v -> {
                if (item.isPlayableOffline()) {
                    playOffline(item);
                } else if (OfflineItem.STATUS_FAILED.equals(item.status) || OfflineItem.STATUS_CANCELLED.equals(item.status)) {
                    retryItem(item);
                }
            });

            holder.moreBtn.setOnClickListener(v -> {
                PopupMenu menu = new PopupMenu(OfflineActivity.this, v);
                if (item.isPlayableOffline()) {
                    menu.getMenu().add(0, 1, 0, "Play offline");
                    if (item.hasVideoFile()) {
                        menu.getMenu().add(0, 2, 1, "Save video to storage");
                    }
                    menu.getMenu().add(0, 3, 2, "Save audio to storage");
                } else if (OfflineItem.STATUS_DOWNLOADING.equals(item.status)
                        || OfflineItem.STATUS_FETCHING.equals(item.status)
                        || OfflineItem.STATUS_QUEUED.equals(item.status)) {
                    menu.getMenu().add(0, 4, 0, "Cancel");
                } else {
                    menu.getMenu().add(0, 5, 0, "Retry");
                }
                menu.getMenu().add(0, 6, 10, "Delete offline copy");

                menu.setOnMenuItemClickListener(mi -> {
                    int id = mi.getItemId();
                    if (id == 1) {
                        playOffline(item);
                        return true;
                    } else if (id == 2) {
                        exportVideo(item);
                        return true;
                    } else if (id == 3) {
                        exportAudio(item);
                        return true;
                    } else if (id == 4) {
                        offlineManager.cancel(item.videoId);
                        return true;
                    } else if (id == 5) {
                        retryItem(item);
                        return true;
                    } else if (id == 6) {
                        new MaterialAlertDialogBuilder(OfflineActivity.this)
                                .setTitle("Delete offline copy?")
                                .setMessage("This removes the app-private offline file. Files already saved to Movies/Music stay untouched.")
                                .setPositiveButton("Delete", (d, w) -> offlineManager.delete(item.videoId))
                                .setNegativeButton("Cancel", null)
                                .show();
                        return true;
                    }
                    return false;
                });
                menu.show();
            });
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        class VH extends RecyclerView.ViewHolder {
            AppCompatImageView thumb;
            TextView title, meta, status, duration;
            LinearProgressIndicator progress;
            AppCompatImageButton moreBtn;

            VH(@NonNull View itemView) {
                super(itemView);
                thumb = itemView.findViewById(R.id.offline_thumb);
                title = itemView.findViewById(R.id.offline_title);
                meta = itemView.findViewById(R.id.offline_meta);
                status = itemView.findViewById(R.id.offline_status);
                duration = itemView.findViewById(R.id.offline_duration);
                progress = itemView.findViewById(R.id.offline_progress);
                moreBtn = itemView.findViewById(R.id.offline_more_button);
            }
        }
    }
}
