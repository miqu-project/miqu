package com.anis.android.watch.playlist;

import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.view.LayoutInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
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
import com.bumptech.glide.Glide;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.floatingactionbutton.FloatingActionButton;

import java.util.ArrayList;
import java.util.List;

public class PlaylistsActivity extends AppCompatActivity {

    private PlaylistManager playlistManager;
    private PlaylistAdapter adapter;

    private final ActivityResultLauncher<Intent> detailLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                    setResult(RESULT_OK, result.getData());
                    finish();
                } else {
                    refreshPlaylists();
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_playlists);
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

        playlistManager = new PlaylistManager(this);

        RecyclerView recyclerView = findViewById(R.id.recycler_playlists);
        recyclerView.setLayoutManager(new LinearLayoutManager(this));
        adapter = new PlaylistAdapter();
        recyclerView.setAdapter(adapter);

        FloatingActionButton fab = findViewById(R.id.fab_new_playlist);
        fab.setOnClickListener(v -> showCreateDialog());

        refreshPlaylists();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshPlaylists();
    }

    private void refreshPlaylists() {
        adapter.setItems(playlistManager.getPlaylists());
    }

    private void showCreateDialog() {
        EditText input = new EditText(this);
        input.setHint("Playlist name");
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        FrameLayout container = wrapEditText(input);

        new MaterialAlertDialogBuilder(this)
                .setTitle("New playlist")
                .setView(container)
                .setPositiveButton("Create", (dialog, which) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty()) {
                        Toast.makeText(this, "Enter a name", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    playlistManager.createPlaylist(name);
                    refreshPlaylists();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showRenameDialog(@NonNull Playlist playlist) {
        EditText input = new EditText(this);
        input.setText(playlist.name);
        input.setSelection(playlist.name.length());
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        FrameLayout container = wrapEditText(input);

        new MaterialAlertDialogBuilder(this)
                .setTitle("Rename playlist")
                .setView(container)
                .setPositiveButton("Save", (dialog, which) -> {
                    String name = input.getText().toString().trim();
                    if (!name.isEmpty()) {
                        playlistManager.renamePlaylist(playlist.id, name);
                        refreshPlaylists();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private FrameLayout wrapEditText(EditText input) {
        FrameLayout container = new FrameLayout(this);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = pad;
        lp.rightMargin = pad;
        lp.topMargin = pad / 2;
        container.addView(input, lp);
        return container;
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            getOnBackPressedDispatcher().onBackPressed();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private class PlaylistAdapter extends RecyclerView.Adapter<PlaylistAdapter.VH> {
        private final List<Playlist> items = new ArrayList<>();

        void setItems(List<Playlist> list) {
            items.clear();
            if (list != null) items.addAll(list);
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_playlist, parent, false);
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull VH holder, int position) {
            Playlist p = items.get(position);
            holder.name.setText(p.name);
            int count = p.items.size();
            holder.count.setText(count == 1 ? "1 video" : count + " videos");

            String cover = p.getCoverThumbnail();
            if (!cover.isEmpty()) {
                holder.cover.setVisibility(View.VISIBLE);
                holder.placeholder.setVisibility(View.GONE);
                Glide.with(PlaylistsActivity.this).load(cover).centerCrop().into(holder.cover);
            } else {
                holder.cover.setVisibility(View.GONE);
                holder.placeholder.setVisibility(View.VISIBLE);
            }

            holder.itemView.setOnClickListener(v -> {
                Intent intent = new Intent(PlaylistsActivity.this, PlaylistDetailActivity.class);
                intent.putExtra(PlaylistDetailActivity.EXTRA_PLAYLIST_ID, p.id);
                detailLauncher.launch(intent);
            });

            if (p.isSystem) {
                holder.moreBtn.setVisibility(View.INVISIBLE);
                holder.moreBtn.setOnClickListener(null);
            } else {
                holder.moreBtn.setVisibility(View.VISIBLE);
                holder.moreBtn.setOnClickListener(v -> {
                    PopupMenu menu = new PopupMenu(PlaylistsActivity.this, v);
                    menu.getMenu().add(0, 1, 0, "Rename");
                    menu.getMenu().add(0, 2, 1, "Delete");
                    menu.setOnMenuItemClickListener(item -> {
                        if (item.getItemId() == 1) {
                            showRenameDialog(p);
                            return true;
                        } else if (item.getItemId() == 2) {
                            new MaterialAlertDialogBuilder(PlaylistsActivity.this)
                                    .setTitle("Delete \"" + p.name + "\"?")
                                    .setMessage("Videos won't be deleted from offline storage.")
                                    .setPositiveButton("Delete", (d, w) -> {
                                        playlistManager.deletePlaylist(p.id);
                                        refreshPlaylists();
                                    })
                                    .setNegativeButton("Cancel", null)
                                    .show();
                            return true;
                        }
                        return false;
                    });
                    menu.show();
                });
            }
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        class VH extends RecyclerView.ViewHolder {
            AppCompatImageView cover, placeholder;
            TextView name, count;
            AppCompatImageButton moreBtn;

            VH(@NonNull View itemView) {
                super(itemView);
                cover = itemView.findViewById(R.id.playlist_cover);
                placeholder = itemView.findViewById(R.id.playlist_placeholder_icon);
                name = itemView.findViewById(R.id.playlist_name);
                count = itemView.findViewById(R.id.playlist_count);
                moreBtn = itemView.findViewById(R.id.playlist_more_button);
            }
        }
    }
}
