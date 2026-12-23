package com.miqu.android.gallery.main.mainactivity;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.animation.PathInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.preference.PreferenceManager;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.Priority;
import com.bumptech.glide.RequestManager;
import com.bumptech.glide.load.DecodeFormat;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.google.android.material.chip.ChipGroup;
import com.miqu.android.gallery.R;
import com.miqu.android.gallery.galleryview.GalleryActivity;
import com.miqu.android.gallery.main.library.Album;
import com.miqu.android.gallery.main.library.AlbumLoader;
import com.miqu.android.gallery.searchactivity.MediaSearch;
import com.miqu.android.gallery.searchactivity.SuggestionAdapter;
import com.miqu.android.gallery.searchactivity.SuggestionAlbumItem;
import com.miqu.android.gallery.searchactivity.SuggestionHeaderItem;
import com.miqu.android.gallery.searchactivity.SuggestionMapper;
import com.miqu.android.gallery.searchactivity.SuggestionMediaItem;
import com.miqu.android.gallery.searchactivity.SuggestionRecentItem;
import com.miqu.android.gallery.viewers.ViewerActivity;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Manages the slide-in search overlay, filter chips, recent searches, and debounced
 * MediaStore + folder search for {@link MainActivity}.
 */
public final class SearchOverlayController {

    private static final long SEARCH_DEBOUNCE_MS = 220;
    private static final int MAX_RECENT_SEARCHES = 6;
    private static final int MAX_FOLDERS_IN_ALL = 5;
    private static final int PRELOAD_AHEAD = 18;
    private static final String PREF_RECENT_SEARCHES = "pref_recent_searches";

    private static final int FILTER_ALL = 0;
    private static final int FILTER_FOLDERS = 1;
    private static final int FILTER_PHOTOS = 2;
    private static final int FILTER_VIDEOS = 3;

    private final Activity activity;
    private final View searchOverlay;
    private final View backButton;
    private final EditText input;
    private final View clearButton;
    private final ChipGroup filterChipGroup;
    private final RecyclerView suggestionsRecycler;
    private final View emptyState;
    private final TextView emptyText;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final AtomicInteger searchGeneration = new AtomicInteger(0);

    private SuggestionAdapter suggestionAdapter;
    private Runnable searchRunnable;
    private Future<?> currentSearchTask;
    private volatile List<SuggestionAlbumItem> allAlbumSuggestions = Collections.emptyList();
    private boolean albumSuggestionsLoaded = false;
    private int activeFilter = FILTER_ALL;
    private boolean isOpen = false;
    private Runnable onStateChanged;

    public void setOnStateChangedListener(@Nullable Runnable listener) {
        this.onStateChanged = listener;
    }

    public SearchOverlayController(@NonNull Activity activity, @Nullable View triggerButton) {
        this.activity = activity;
        this.searchOverlay = activity.findViewById(R.id.search_overlay);
        this.backButton = activity.findViewById(R.id.search_overlay_back_button);
        this.input = activity.findViewById(R.id.search_overlay_input);
        this.clearButton = activity.findViewById(R.id.search_overlay_clear_button);
        this.filterChipGroup = activity.findViewById(R.id.search_filter_chip_group);
        this.suggestionsRecycler = activity.findViewById(R.id.search_suggestions_recycler);
        this.emptyState = activity.findViewById(R.id.search_empty_state);
        this.emptyText = activity.findViewById(R.id.search_empty_text);
        setup(triggerButton);
    }

    private void setup(@Nullable View triggerButton) {
        if (suggestionsRecycler != null) {
            suggestionsRecycler.setItemAnimator(null);
            suggestionsRecycler.setItemViewCacheSize(20);

            RecyclerView.RecycledViewPool pool = new RecyclerView.RecycledViewPool();
            pool.setMaxRecycledViews(SuggestionAdapter.TYPE_MEDIA, 45);
            pool.setMaxRecycledViews(SuggestionAdapter.TYPE_FOLDER, 15);
            pool.setMaxRecycledViews(SuggestionAdapter.TYPE_RECENT, 10);
            pool.setMaxRecycledViews(SuggestionAdapter.TYPE_HEADER, 10);
            suggestionsRecycler.setRecycledViewPool(pool);

            GridLayoutManager grid = new GridLayoutManager(activity, 3);
            suggestionAdapter = new SuggestionAdapter(activity);
            GridLayoutManager.SpanSizeLookup spanLookup = new GridLayoutManager.SpanSizeLookup() {
                @Override
                public int getSpanSize(int position) {
                    return suggestionAdapter.isFullWidth(position) ? 3 : 1;
                }
            };
            spanLookup.setSpanIndexCacheEnabled(true);
            spanLookup.setSpanGroupIndexCacheEnabled(true);
            grid.setSpanSizeLookup(spanLookup);
            suggestionsRecycler.setLayoutManager(grid);
            suggestionAdapter.setOnSuggestionClickListener(item -> {
                String currentQuery = currentQuery();
                if (item instanceof SuggestionRecentItem) {
                    String q = ((SuggestionRecentItem) item).query;
                    if (input != null) {
                        input.setText(q);
                        input.setSelection(q.length());
                    }
                    performSearchNow(q);
                } else if (item instanceof SuggestionAlbumItem) {
                    saveRecentSearch(currentQuery);
                    SuggestionAlbumItem album = (SuggestionAlbumItem) item;
                    Intent intent = new Intent(activity, GalleryActivity.class);
                    intent.putExtra("album_id", album.albumId);
                    intent.putExtra("album_name", album.albumName);
                    activity.startActivity(intent);
                } else if (item instanceof SuggestionMediaItem) {
                    saveRecentSearch(currentQuery);
                    SuggestionMediaItem media = (SuggestionMediaItem) item;
                    Intent intent = new Intent(activity, ViewerActivity.class);
                    intent.putExtra("clicked_uri", media.mediaUri.toString());
                    try {
                        intent.putExtra("clicked_id", Long.parseLong(media.mediaId));
                    } catch (NumberFormatException ignored) {}
                    intent.putExtra("album_id", media.albumId);
                    activity.startActivity(intent);
                }
            });
            suggestionAdapter.setOnRecentRemoveListener(q -> {
                removeRecentSearch(q);
                if (currentQuery().isEmpty()) {
                    renderIdleState();
                }
            });
            suggestionsRecycler.setAdapter(suggestionAdapter);
            attachPreloader(suggestionsRecycler, suggestionAdapter);
        }

        if (filterChipGroup != null) {
            filterChipGroup.setOnCheckedStateChangeListener((group, checkedIds) -> {
                int id = checkedIds.isEmpty() ? R.id.chip_filter_all : checkedIds.get(0);
                if (id == R.id.chip_filter_folders) {
                    activeFilter = FILTER_FOLDERS;
                } else if (id == R.id.chip_filter_photos) {
                    activeFilter = FILTER_PHOTOS;
                } else if (id == R.id.chip_filter_videos) {
                    activeFilter = FILTER_VIDEOS;
                } else {
                    activeFilter = FILTER_ALL;
                }
                performSearchNow(currentQuery());
            });
        }

        if (triggerButton != null) {
            triggerButton.setOnClickListener(v -> show());
        }
        if (backButton != null) {
            backButton.setOnClickListener(v -> hide());
        }
        if (clearButton != null) {
            clearButton.setOnClickListener(v -> {
                if (input != null) {
                    input.setText("");
                    input.requestFocus();
                    showKeyboard(input);
                }
            });
        }
        if (input != null) {
            input.addTextChangedListener(new TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

                @Override
                public void onTextChanged(CharSequence s, int start, int before, int count) {
                    String query = s != null ? s.toString().trim() : "";
                    if (clearButton != null) {
                        clearButton.setVisibility(
                                s != null && s.length() > 0 ? View.VISIBLE : View.GONE);
                    }
                    if (searchRunnable != null) {
                        handler.removeCallbacks(searchRunnable);
                    }
                    searchRunnable = () -> performSearch(query);
                    handler.postDelayed(searchRunnable, SEARCH_DEBOUNCE_MS);
                }

                @Override
                public void afterTextChanged(Editable s) {}
            });
            input.setOnEditorActionListener((v, actionId, event) -> {
                if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                    String query = currentQuery();
                    saveRecentSearch(query);
                    performSearchNow(query);
                    hideKeyboard();
                    return true;
                }
                return false;
            });
        }
    }

    private void attachPreloader(@NonNull RecyclerView recyclerView, @NonNull SuggestionAdapter adapter) {
        recyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            private int lastStart = -1;
            private int lastEnd = -1;
            private boolean lastDown = true;

            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                if (dy == 0) return;
                RecyclerView.LayoutManager lm = rv.getLayoutManager();
                if (!(lm instanceof GridLayoutManager)) return;

                List<Object> items = adapter.getItems();
                if (items.isEmpty()) return;

                GridLayoutManager glm = (GridLayoutManager) lm;
                boolean scrollingDown = dy > 0;
                int start;
                int end;
                if (scrollingDown) {
                    int lastVisible = glm.findLastVisibleItemPosition();
                    if (lastVisible == RecyclerView.NO_POSITION) return;
                    start = lastVisible + 1;
                    end = Math.min(items.size(), start + PRELOAD_AHEAD);
                } else {
                    int firstVisible = glm.findFirstVisibleItemPosition();
                    if (firstVisible == RecyclerView.NO_POSITION) return;
                    end = firstVisible;
                    start = Math.max(0, end - PRELOAD_AHEAD);
                }

                if (start >= end) return;
                if (scrollingDown == lastDown && start == lastStart && end == lastEnd) return;

                int preloadStart = start;
                int preloadEnd = end;
                if (scrollingDown == lastDown && lastStart != -1 && lastEnd != -1) {
                    if (scrollingDown && start >= lastStart && start < lastEnd) {
                        preloadStart = lastEnd;
                    } else if (!scrollingDown && end <= lastEnd && end > lastStart) {
                        preloadEnd = lastStart;
                    }
                }

                lastDown = scrollingDown;
                lastStart = start;
                lastEnd = end;

                if (preloadStart >= preloadEnd) return;

                int tilePx = adapter.getTileSizePx();
                RequestManager glide = Glide.with(rv);
                for (int i = preloadStart; i < preloadEnd; i++) {
                    Object obj = items.get(i);
                    if (!(obj instanceof SuggestionMediaItem)) continue;
                    SuggestionMediaItem media = (SuggestionMediaItem) obj;
                    glide.load(media.mediaUri)
                            .override(tilePx, tilePx)
                            .centerCrop()
                            .format(DecodeFormat.PREFER_RGB_565)
                            .priority(Priority.LOW)
                            .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                            .preload(tilePx, tilePx);
                }
            }
        });
    }

    public boolean isOpen() {
        return isOpen;
    }

    public void show() {
        if (searchOverlay == null) return;
        isOpen = true;
        if (onStateChanged != null) onStateChanged.run();
        String currentText = input != null && input.getText() != null
                ? input.getText().toString()
                : "";
        if (clearButton != null) {
            clearButton.setVisibility(currentText.isEmpty() ? View.GONE : View.VISIBLE);
        }
        loadAlbumSuggestionsIfNeeded();
        if (currentQuery().isEmpty()) {
            renderIdleState();
        }

        searchOverlay.animate().cancel();
        float startX = searchOverlay.getWidth() > 0
                ? searchOverlay.getWidth()
                : activity.getResources().getDisplayMetrics().widthPixels;
        searchOverlay.setTranslationX(startX);
        searchOverlay.setAlpha(0.92f);
        searchOverlay.setVisibility(View.VISIBLE);
        searchOverlay.animate()
                .translationX(0f)
                .alpha(1f)
                .setDuration(240)
                .setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f))
                .withEndAction(() -> {
                    if (isOpen && input != null) {
                        input.requestFocus();
                        input.setSelection(input.getText().length());
                        showKeyboard(input);
                    }
                })
                .start();
    }

    public void hide() {
        if (searchOverlay == null || !isOpen) return;
        isOpen = false;
        if (onStateChanged != null) onStateChanged.run();
        hideKeyboard();
        searchOverlay.animate().cancel();
        float endX = searchOverlay.getWidth() > 0
                ? searchOverlay.getWidth()
                : activity.getResources().getDisplayMetrics().widthPixels;
        searchOverlay.animate()
                .translationX(endX)
                .alpha(0.9f)
                .setDuration(190)
                .setInterpolator(new PathInterpolator(0.4f, 0f, 1f, 1f))
                .withEndAction(() -> {
                    if (!isOpen && searchOverlay != null) {
                        searchOverlay.setVisibility(View.GONE);
                        searchOverlay.setTranslationX(0f);
                        searchOverlay.setAlpha(1f);
                    }
                })
                .start();
    }

    public void release() {
        if (searchRunnable != null) {
            handler.removeCallbacks(searchRunnable);
            searchRunnable = null;
        }
        if (currentSearchTask != null) {
            currentSearchTask.cancel(true);
            currentSearchTask = null;
        }
        if (!executor.isShutdown()) {
            executor.shutdownNow();
        }
    }

    private boolean isActivityAlive() {
        return !activity.isFinishing() && !activity.isDestroyed();
    }

    private String currentQuery() {
        return input != null && input.getText() != null
                ? input.getText().toString().trim()
                : "";
    }

    private void performSearchNow(String query) {
        if (searchRunnable != null) {
            handler.removeCallbacks(searchRunnable);
            searchRunnable = null;
        }
        performSearch(query);
    }

    private void loadAlbumSuggestionsIfNeeded() {
        if (albumSuggestionsLoaded || executor.isShutdown()) return;
        albumSuggestionsLoaded = true;
        executor.execute(() -> {
            List<Album> albums = new AlbumLoader().getRegularAlbums(activity);
            List<SuggestionAlbumItem> suggestions = SuggestionMapper.fromAlbums(albums);
            allAlbumSuggestions = Collections.unmodifiableList(new ArrayList<>(suggestions));

            activity.runOnUiThread(() -> {
                if (!isActivityAlive()) return;
                if (currentQuery().isEmpty()) {
                    renderIdleState();
                } else {
                    performSearch(currentQuery());
                }
            });
        });
    }

    private void renderIdleState() {
        if (suggestionAdapter == null) return;
        searchGeneration.incrementAndGet();
        if (currentSearchTask != null) {
            currentSearchTask.cancel(true);
            currentSearchTask = null;
        }
        List<Object> items = new ArrayList<>();
        List<SuggestionAlbumItem> albums = allAlbumSuggestions;

        if (activeFilter == FILTER_FOLDERS) {
            if (!albums.isEmpty()) {
                items.add(new SuggestionHeaderItem("Folders", albums.size()));
                items.addAll(albums);
            }
            submitResults(items, null, "No folders found");
            return;
        }

        if (activeFilter == FILTER_ALL) {
            List<String> recent = loadRecentSearches();
            if (!recent.isEmpty()) {
                items.add(new SuggestionHeaderItem("Recent", 0));
                for (String q : recent) {
                    items.add(new SuggestionRecentItem(q));
                }
            }

            boolean showFolders = PreferenceManager.getDefaultSharedPreferences(activity)
                    .getBoolean("pref_show_folders_in_search", false);
            if (showFolders && !albums.isEmpty()) {
                items.add(new SuggestionHeaderItem("Folders", albums.size()));
                int limit = Math.min(MAX_FOLDERS_IN_ALL, albums.size());
                for (int i = 0; i < limit; i++) {
                    items.add(albums.get(i));
                }
            }
            submitResults(items, null, "Search folders, photos, and videos");
            return;
        }

        String hint = activeFilter == FILTER_PHOTOS
                ? "Type to search photos by name"
                : "Type to search videos by name";
        submitResults(items, null, hint);
    }

    private void performSearch(String query) {
        if (suggestionAdapter == null) return;
        if (query.isEmpty()) {
            renderIdleState();
            return;
        }
        if (executor.isShutdown()) return;

        final int gen = searchGeneration.incrementAndGet();
        final int filter = activeFilter;
        final List<Object> oldSnapshot = new ArrayList<>(suggestionAdapter.getItems());

        if (currentSearchTask != null) {
            currentSearchTask.cancel(true);
        }

        currentSearchTask = executor.submit(() -> {
            if (Thread.currentThread().isInterrupted() || gen != searchGeneration.get()) return;

            List<SuggestionAlbumItem> albums = allAlbumSuggestions;
            List<SuggestionAlbumItem> folderMatches = new ArrayList<>();
            if (filter == FILTER_ALL || filter == FILTER_FOLDERS) {
                String lower = query.toLowerCase();
                for (SuggestionAlbumItem item : albums) {
                    if (item.albumName != null && item.albumName.toLowerCase().contains(lower)) {
                        folderMatches.add(item);
                    }
                }
            }

            if (Thread.currentThread().isInterrupted() || gen != searchGeneration.get()) return;

            boolean includeImages = (filter == FILTER_ALL || filter == FILTER_PHOTOS);
            boolean includeVideos = (filter == FILTER_ALL || filter == FILTER_VIDEOS);
            List<SuggestionMediaItem> mediaMatches = (includeImages || includeVideos)
                    ? MediaSearch.searchMedia(activity, query, includeImages, includeVideos)
                    : Collections.emptyList();

            if (Thread.currentThread().isInterrupted() || gen != searchGeneration.get()) return;

            List<Object> results = new ArrayList<>();
            if (!folderMatches.isEmpty()) {
                int displayCount = (filter == FILTER_ALL)
                        ? Math.min(MAX_FOLDERS_IN_ALL, folderMatches.size())
                        : folderMatches.size();
                results.add(new SuggestionHeaderItem("Folders", folderMatches.size()));
                for (int i = 0; i < displayCount; i++) {
                    results.add(folderMatches.get(i));
                }
            }
            if (!mediaMatches.isEmpty()) {
                String mediaHeader = filter == FILTER_PHOTOS
                        ? "Photos"
                        : filter == FILTER_VIDEOS ? "Videos" : "Photos & Videos";
                results.add(new SuggestionHeaderItem(mediaHeader, mediaMatches.size()));
                results.addAll(mediaMatches);
            }

            final DiffUtil.DiffResult diffResult = (!oldSnapshot.isEmpty() && !results.isEmpty())
                    ? suggestionAdapter.calculateDiff(oldSnapshot, results)
                    : null;

            activity.runOnUiThread(() -> {
                if (!isActivityAlive() || gen != searchGeneration.get()) return;
                String emptyMessage = "No results for \"" + query + "\"";
                submitResults(results, diffResult, emptyMessage);
            });
        });
    }

    private void submitResults(
            @NonNull List<Object> items,
            @Nullable DiffUtil.DiffResult diffResult,
            String emptyMessage
    ) {
        if (suggestionAdapter == null) return;
        if (diffResult != null) {
            suggestionAdapter.applyDiffResult(items, diffResult);
        } else {
            suggestionAdapter.submitList(items);
        }
        boolean isEmpty = items.isEmpty();
        if (emptyState != null) {
            emptyState.setVisibility(isEmpty ? View.VISIBLE : View.GONE);
        }
        if (suggestionsRecycler != null) {
            suggestionsRecycler.setVisibility(isEmpty ? View.GONE : View.VISIBLE);
        }
        if (isEmpty && emptyText != null) {
            emptyText.setText(emptyMessage);
        }
    }

    private List<String> loadRecentSearches() {
        List<String> list = new ArrayList<>();
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(activity);
        String raw = prefs.getString(PREF_RECENT_SEARCHES, null);
        if (raw == null || raw.isEmpty()) return list;
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                String q = array.optString(i, "").trim();
                if (!q.isEmpty()) list.add(q);
            }
        } catch (JSONException ignored) {}
        return list;
    }

    private void saveRecentSearch(String query) {
        if (query == null) return;
        String trimmed = query.trim();
        if (trimmed.length() < 2) return;
        List<String> recent = loadRecentSearches();
        recent.removeIf(q -> q.equalsIgnoreCase(trimmed));
        recent.add(0, trimmed);
        while (recent.size() > MAX_RECENT_SEARCHES) {
            recent.remove(recent.size() - 1);
        }
        persistRecentSearches(recent);
    }

    private void removeRecentSearch(String query) {
        if (query == null) return;
        List<String> recent = loadRecentSearches();
        recent.removeIf(q -> q.equalsIgnoreCase(query));
        persistRecentSearches(recent);
    }

    private void persistRecentSearches(List<String> list) {
        JSONArray array = new JSONArray();
        for (String q : list) {
            array.put(q);
        }
        PreferenceManager.getDefaultSharedPreferences(activity)
                .edit()
                .putString(PREF_RECENT_SEARCHES, array.toString())
                .apply();
    }

    private void showKeyboard(View target) {
        InputMethodManager imm = (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null && target != null) {
            imm.showSoftInput(target, InputMethodManager.SHOW_IMPLICIT);
        }
    }

    private void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
        View focus = activity.getCurrentFocus();
        if (imm != null && focus != null) {
            imm.hideSoftInputFromWindow(focus.getWindowToken(), 0);
            focus.clearFocus();
        }
    }
}
