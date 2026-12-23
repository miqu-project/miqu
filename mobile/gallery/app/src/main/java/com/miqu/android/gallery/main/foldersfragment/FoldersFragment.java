package com.miqu.android.gallery.main.foldersfragment;

import android.database.ContentObserver;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.miqu.android.gallery.R;
import com.miqu.android.gallery.utils.SharedMediaPool;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class FoldersFragment extends Fragment {

    private ExecutorService executorService;
    private FoldersAdapter foldersAdapter;

    private TextView emptyText;
    private LinearProgressIndicator progressBar;

    private long lastLoadedVersion = -1;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Runnable debouncedReloadRunnable = this::loadAlbums;
    private ContentObserver mediaStoreObserver;

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container,
                             Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_album, container, false);

        executorService = Executors.newSingleThreadExecutor();

        RecyclerView recyclerAlbums = view.findViewById(R.id.recyclerAlbums);
         progressBar = view.findViewById(R.id.progressBar);
         emptyText = view.findViewById(R.id.emptyText);

        // Setup grid layout for albums (2 columns)
        GridLayoutManager layoutManager = new GridLayoutManager(requireContext(), 2);
        recyclerAlbums.setLayoutManager(layoutManager);

        List<Album> albumList = new ArrayList<>();
        foldersAdapter = new FoldersAdapter(requireContext(), albumList);

        recyclerAlbums.setAdapter(foldersAdapter);

        final int appBarHeightPx = getResources().getDimensionPixelSize(R.dimen.main_app_bar_height);
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(view, (v, insets) -> {
            androidx.core.graphics.Insets statusBars = insets.getInsets(
                    androidx.core.view.WindowInsetsCompat.Type.statusBars());
            int topOffset = statusBars.top + appBarHeightPx;
            recyclerAlbums.setPadding(
                    recyclerAlbums.getPaddingLeft(),
                    topOffset,
                    recyclerAlbums.getPaddingRight(),
                    recyclerAlbums.getPaddingBottom()
            );
            if (progressBar != null && progressBar.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) progressBar.getLayoutParams();
                lp.topMargin = topOffset;
                progressBar.setLayoutParams(lp);
            }
            return insets;
        });

        // Load albums
        registerMediaStoreObserver();
        loadAlbums();

        return view;
    }

    @Override
    public void onResume() {
        super.onResume();
        if (SharedMediaPool.getMediaVersion() != lastLoadedVersion) {
            loadAlbums();
        }
    }

    private void registerMediaStoreObserver() {
        if (mediaStoreObserver != null || getContext() == null) return;
        mediaStoreObserver = new ContentObserver(mainHandler) {
            @Override
            public void onChange(boolean selfChange) {
                SharedMediaPool.notifyMediaChanged();
                if (isResumed()) {
                    mainHandler.removeCallbacks(debouncedReloadRunnable);
                    mainHandler.postDelayed(debouncedReloadRunnable, 350);
                }
            }
        };
        requireContext().getContentResolver().registerContentObserver(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, mediaStoreObserver);
        requireContext().getContentResolver().registerContentObserver(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, mediaStoreObserver);
    }

    public void reloadAlbums() {
        loadAlbums();
    }

    private void loadAlbums() {
        lastLoadedVersion = SharedMediaPool.getMediaVersion();
        if (progressBar != null) progressBar.setVisibility(View.VISIBLE);
        executorService.execute(() -> {
            try {
                List<Album> albums = new AlbumLoader().getAllAlbums(requireContext());


                if (isAdded()) requireActivity().runOnUiThread(() -> {
                    if (!isAdded()) return;
                    progressBar.setVisibility(View.GONE);

                    if (albums.isEmpty()) {
                        emptyText.setVisibility(View.VISIBLE);
                    } else {
                        emptyText.setVisibility(View.GONE);
                        foldersAdapter.updateAlbums(albums);
                    }
                });
            } catch (Exception e) {
                if (isAdded()) requireActivity().runOnUiThread(() -> {
                    if (!isAdded()) return;
                    progressBar.setVisibility(View.GONE);
                    emptyText.setVisibility(View.VISIBLE);
                    emptyText.setText("Error loading albums");
                });
            }
        });
    }


    @Override
    public void onDestroyView() {
        super.onDestroyView();
        mainHandler.removeCallbacks(debouncedReloadRunnable);
        if (mediaStoreObserver != null && getContext() != null) {
            getContext().getContentResolver().unregisterContentObserver(mediaStoreObserver);
            mediaStoreObserver = null;
        }
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (executorService != null) {
            executorService.shutdown();
        }
    }
}