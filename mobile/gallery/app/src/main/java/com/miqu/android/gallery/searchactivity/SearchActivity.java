package com.miqu.android.gallery.searchactivity;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.preference.PreferenceManager;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.miqu.android.gallery.R;
import com.miqu.android.gallery.galleryview.GalleryActivity;
import com.miqu.android.gallery.main.foldersfragment.Album;
import com.miqu.android.gallery.main.foldersfragment.AlbumLoader;
import com.miqu.android.gallery.viewers.ViewerActivity;
import com.google.android.material.search.SearchView;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class SearchActivity extends AppCompatActivity {

    private static final long SEARCH_DEBOUNCE_MS = 300;

    private final Handler searchHandler = new Handler(Looper.getMainLooper());
    private Runnable searchRunnable;
    private SearchView searchView;
    private RecyclerView suggestionsRecyclerView;

    private SuggestionAdapter suggestionAdapter;

    List<SuggestionAlbumItem> allAlbumSuggestions = new ArrayList<>();
    private ExecutorService executorService;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_search);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, 0, systemBars.right, 0);
            return insets;
        });
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.app_bar), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(0, systemBars.top, 0, 0);
            return insets;
        });
        searchView = findViewById(R.id.search_view);

        suggestionsRecyclerView = findViewById(R.id.search_results);
        final int basePad = Math.round(10 * getResources().getDisplayMetrics().density);
        ViewCompat.setOnApplyWindowInsetsListener(suggestionsRecyclerView, (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(basePad, basePad, basePad, basePad + systemBars.bottom);
            return insets;
        });
        executorService = Executors.newSingleThreadExecutor();
        setupSearch();


    }

    private void setupSearch() {

        GridLayoutManager layoutManager = new GridLayoutManager(this, 3);
        suggestionsRecyclerView.setLayoutManager(layoutManager);

        suggestionAdapter = new SuggestionAdapter(this);

        suggestionAdapter.setOnSuggestionClickListener(item -> {

            if (item instanceof SuggestionAlbumItem) {

                SuggestionAlbumItem album = (SuggestionAlbumItem) item;

                Intent intent = new Intent(this, GalleryActivity.class);
                intent.putExtra("album_id", album.albumId);
                intent.putExtra("album_name", album.albumName);
                startActivity(intent);

            } else if (item instanceof SuggestionMediaItem) {

                SuggestionMediaItem media = (SuggestionMediaItem) item;

                Intent intent = new Intent(this, ViewerActivity.class);
                intent.putExtra("clicked_uri", media.mediaUri.toString());
                intent.putExtra("album_id", media.albumId);
                startActivity(intent);
            }
        });

        suggestionsRecyclerView.setAdapter(suggestionAdapter);

        searchView.getEditText().addTextChangedListener(new TextWatcher() {

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {

                String query = s.toString().trim();

                if (searchRunnable != null) {
                    searchHandler.removeCallbacks(searchRunnable);
                }

                searchRunnable = () -> performSearch(query);

                searchHandler.postDelayed(searchRunnable, SEARCH_DEBOUNCE_MS);
            }

            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void afterTextChanged(Editable s) {}
        });
        searchView.addTransitionListener((searchView, previousState, newState) -> {

            if (newState == SearchView.TransitionState.SHOWN && allAlbumSuggestions.isEmpty()) {

                executorService.execute(() -> {

                    boolean showFolders =
                            PreferenceManager.getDefaultSharedPreferences(this)
                                    .getBoolean("pref_show_folders_in_search", false);

                    if (!showFolders) return;

                    List<Album> albums =
                            new AlbumLoader().getRegularAlbums(this);

                    List<SuggestionAlbumItem> suggestions =
                            SuggestionMapper.fromAlbums(albums);

                    allAlbumSuggestions = suggestions;

                  runOnUiThread(() ->
                            suggestionAdapter.submitList(new ArrayList<>(allAlbumSuggestions))
                    );
                });
            } else if (newState == SearchView.TransitionState.HIDING) {
                finish();
            }
        });

        searchView.post(() -> searchView.show());

    }


    private void performSearch(String query) {

        if (query.isEmpty()) {
            suggestionAdapter.submitList(new ArrayList<>(allAlbumSuggestions));
            return;
        }

        executorService.execute(() -> {

            List<Object> results = new ArrayList<>();

            String lower = query.toLowerCase();

            for (SuggestionAlbumItem item : allAlbumSuggestions) {
                if (item.albumName != null && item.albumName.toLowerCase().contains(lower)) {
                    results.add(item);
                }
            }

            results.addAll(MediaSearch.searchImages(this, query));
            results.addAll(MediaSearch.searchVideos(this, query));

        runOnUiThread(() -> suggestionAdapter.submitList(results));
        });
    }




    @Override
    public void onDestroy() {
        super.onDestroy();
        if (executorService != null && !executorService.isShutdown()) {
            executorService.shutdown();
        }
    }
}