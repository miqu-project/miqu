package com.miqu.android.gallery.main.library;

import android.database.ContentObserver;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.view.View;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.appbar.AppBarLayout;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.floatingactionbutton.FloatingActionButton;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.miqu.android.gallery.R;
import com.miqu.android.gallery.utils.SharedMediaPool;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class LibrarySectionActivity extends AppCompatActivity {

    public static final String EXTRA_SECTION = "section";
    public static final String SECTION_FOLDERS = "device_folders";
    public static final String SECTION_USER_ALBUMS = "user_albums";

    private String section;
    private ExecutorService executorService;
    private LibraryAdapter adapter;
    private LinearProgressIndicator progressBar;
    private TextView emptyText;
    private long lastLoadedVersion = -1;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Runnable debouncedReloadRunnable = this::loadSection;
    private ContentObserver mediaStoreObserver;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_library_section);

        section = getIntent().getStringExtra(EXTRA_SECTION);
        if (section == null) {
            section = SECTION_FOLDERS;
        }
        boolean isUserAlbums = SECTION_USER_ALBUMS.equals(section);

        AppBarLayout appBarLayout = findViewById(R.id.appBarLayout);
        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setTitle(isUserAlbums ? "Your Albums" : "Device Folders");
        toolbar.setNavigationOnClickListener(v -> getOnBackPressedDispatcher().onBackPressed());

        RecyclerView recyclerView = findViewById(R.id.recyclerSection);
        progressBar = findViewById(R.id.progressBar);
        emptyText = findViewById(R.id.emptyText);
        FloatingActionButton fabNewAlbum = findViewById(R.id.fabNewAlbum);

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root), (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            appBarLayout.setPadding(0, bars.top, 0, 0);
            recyclerView.setPadding(
                    recyclerView.getPaddingLeft(),
                    recyclerView.getPaddingTop(),
                    recyclerView.getPaddingRight(),
                    bars.bottom + dp(88)
            );
            if (fabNewAlbum.getLayoutParams() instanceof android.view.ViewGroup.MarginLayoutParams) {
                android.view.ViewGroup.MarginLayoutParams lp =
                        (android.view.ViewGroup.MarginLayoutParams) fabNewAlbum.getLayoutParams();
                lp.bottomMargin = bars.bottom + dp(16);
                fabNewAlbum.setLayoutParams(lp);
            }
            return insets;
        });

        executorService = Executors.newSingleThreadExecutor();
        adapter = new LibraryAdapter(this);
        adapter.setOnUserAlbumsChangedListener(() -> {
            SharedMediaPool.notifyMediaChanged();
            loadSection();
        });

        recyclerView.setLayoutManager(new GridLayoutManager(this, 2));
        recyclerView.setAdapter(adapter);

        if (isUserAlbums) {
            fabNewAlbum.setVisibility(View.VISIBLE);
            fabNewAlbum.setOnClickListener(v ->
                    UserAlbumDialogs.showCreateDialog(this, (id, name) -> {
                        SharedMediaPool.notifyMediaChanged();
                        loadSection();
                    }));
        }

        registerMediaStoreObserver();
        loadSection();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (SharedMediaPool.getMediaVersion() != lastLoadedVersion) {
            loadSection();
        }
    }

    private void registerMediaStoreObserver() {
        if (mediaStoreObserver != null) return;
        mediaStoreObserver = new ContentObserver(mainHandler) {
            @Override
            public void onChange(boolean selfChange) {
                SharedMediaPool.notifyMediaChanged();
                mainHandler.removeCallbacks(debouncedReloadRunnable);
                mainHandler.postDelayed(debouncedReloadRunnable, 350);
            }
        };
        getContentResolver().registerContentObserver(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, mediaStoreObserver);
        getContentResolver().registerContentObserver(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, mediaStoreObserver);
    }

    private void loadSection() {
        lastLoadedVersion = SharedMediaPool.getMediaVersion();
        progressBar.setVisibility(View.VISIBLE);
        boolean isUserAlbums = SECTION_USER_ALBUMS.equals(section);

        executorService.execute(() -> {
            try {
                AlbumLoader loader = new AlbumLoader();
                List<Album> albums = isUserAlbums
                        ? loader.getUserAlbums(this)
                        : loader.getRegularAlbums(this);

                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    progressBar.setVisibility(View.GONE);
                    if (isUserAlbums) {
                        emptyText.setVisibility(View.GONE);
                        adapter.updateUserAlbums(albums);
                    } else if (albums.isEmpty()) {
                        emptyText.setText("No device folders found");
                        emptyText.setVisibility(View.VISIBLE);
                        adapter.updateFolders(albums);
                    } else {
                        emptyText.setVisibility(View.GONE);
                        adapter.updateFolders(albums);
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    progressBar.setVisibility(View.GONE);
                    emptyText.setText("Error loading items");
                    emptyText.setVisibility(View.VISIBLE);
                });
            }
        });
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        mainHandler.removeCallbacks(debouncedReloadRunnable);
        if (mediaStoreObserver != null) {
            getContentResolver().unregisterContentObserver(mediaStoreObserver);
            mediaStoreObserver = null;
        }
        if (executorService != null) {
            executorService.shutdown();
        }
    }
}
