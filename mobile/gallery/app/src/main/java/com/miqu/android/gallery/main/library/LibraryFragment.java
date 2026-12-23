package com.miqu.android.gallery.main.library;

import android.content.Intent;
import android.database.ContentObserver;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.widget.NestedScrollView;
import androidx.fragment.app.Fragment;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.DecodeFormat;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.miqu.android.gallery.R;
import com.miqu.android.gallery.db.UserAlbumsDatabase;
import com.miqu.android.gallery.utils.SharedMediaPool;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class LibraryFragment extends Fragment {

    private static final int PREVIEW_LIMIT = 12;

    private ExecutorService executorService;

    private LinearLayout specialList;
    private View specialDivider;
    private LinearLayout foldersList;
    private View foldersScroll;
    private View foldersEmpty;
    private TextView foldersCount;
    private LinearLayout albumsList;
    private View albumsScroll;
    private View albumsEmpty;
    private TextView albumsCount;
    private LinearLayout placesList;
    private View placesScroll;
    private TextView placesEmpty;
    private TextView placesCount;

    private TextView emptyText;
    private LinearProgressIndicator progressBar;

    private long lastLoadedVersion = -1;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Runnable debouncedReloadRunnable = this::loadLibrary;
    private ContentObserver mediaStoreObserver;

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container,
                             Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_library, container, false);

        executorService = Executors.newSingleThreadExecutor();

        NestedScrollView scrollView = view.findViewById(R.id.libraryScrollView);
        progressBar = view.findViewById(R.id.progressBar);
        emptyText = view.findViewById(R.id.emptyText);

        specialList = view.findViewById(R.id.library_list_special);
        specialDivider = view.findViewById(R.id.library_divider_special);

        View foldersHeader = view.findViewById(R.id.library_header_folders);
        foldersList = view.findViewById(R.id.library_list_folders);
        foldersScroll = view.findViewById(R.id.library_scroll_folders);
        foldersEmpty = view.findViewById(R.id.library_empty_folders);
        foldersCount = view.findViewById(R.id.library_count_folders);

        View albumsHeader = view.findViewById(R.id.library_header_albums);
        albumsList = view.findViewById(R.id.library_list_albums);
        albumsScroll = view.findViewById(R.id.library_scroll_albums);
        albumsEmpty = view.findViewById(R.id.library_empty_albums);
        albumsCount = view.findViewById(R.id.library_count_albums);

        View placesHeader = view.findViewById(R.id.library_header_places);
        placesList = view.findViewById(R.id.library_list_places);
        placesScroll = view.findViewById(R.id.library_scroll_places);
        placesEmpty = view.findViewById(R.id.library_empty_places);
        placesCount = view.findViewById(R.id.library_count_places);

        foldersHeader.setOnClickListener(v -> openSection(LibrarySectionActivity.SECTION_FOLDERS));
        albumsHeader.setOnClickListener(v -> openSection(LibrarySectionActivity.SECTION_USER_ALBUMS));
        placesHeader.setOnClickListener(v -> openPlaces());
        placesEmpty.setOnClickListener(v -> openPlaces());

        final int appBarHeightPx = getResources().getDimensionPixelSize(R.dimen.main_app_bar_height);
        ViewCompat.setOnApplyWindowInsetsListener(view, (v, insets) -> {
            Insets statusBars = insets.getInsets(WindowInsetsCompat.Type.statusBars());
            int topOffset = statusBars.top + appBarHeightPx;
            scrollView.setPadding(
                    scrollView.getPaddingLeft(),
                    topOffset,
                    scrollView.getPaddingRight(),
                    scrollView.getPaddingBottom()
            );
            if (progressBar != null && progressBar.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) progressBar.getLayoutParams();
                lp.topMargin = topOffset;
                progressBar.setLayoutParams(lp);
            }
            return insets;
        });

        registerMediaStoreObserver();
        loadLibrary();

        return view;
    }

    private void openSection(String section) {
        if (!isAdded()) return;
        Intent intent = new Intent(requireContext(), LibrarySectionActivity.class);
        intent.putExtra(LibrarySectionActivity.EXTRA_SECTION, section);
        startActivity(intent);
    }

    private void openPlaces() {
        if (!isAdded()) return;
        startActivity(new Intent(requireContext(), PlacesActivity.class));
    }

    @Override
    public void onResume() {
        super.onResume();
        if (SharedMediaPool.getMediaVersion() != lastLoadedVersion) {
            loadLibrary();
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

    public void reloadLibrary() {
        loadLibrary();
    }

    private void loadLibrary() {
        lastLoadedVersion = SharedMediaPool.getMediaVersion();
        if (progressBar != null) progressBar.setVisibility(View.VISIBLE);
        executorService.execute(() -> {
            try {
                AlbumLoader loader = new AlbumLoader();
                List<Album> specialAlbums = loader.getSpecialAlbums();
                List<Album> deviceFolders = loader.getRegularAlbums(requireContext());
                List<Album> userAlbums = loader.getUserAlbums(requireContext());

                if (isAdded()) requireActivity().runOnUiThread(() -> {
                    if (!isAdded()) return;
                    progressBar.setVisibility(View.GONE);

                    if (specialAlbums.isEmpty() && deviceFolders.isEmpty() && userAlbums.isEmpty()) {
                        emptyText.setVisibility(View.VISIBLE);
                    } else {
                        emptyText.setVisibility(View.GONE);
                        bindSections(specialAlbums, deviceFolders, userAlbums);
                    }
                });

                // Load Places asynchronously after the core sections are rendered
                if (!isAdded()) return;
                if (!PlacesLoader.hasMediaLocationPermission(requireContext())) {
                    if (isAdded()) requireActivity().runOnUiThread(() -> {
                        if (!isAdded()) return;
                        placesCount.setText("");
                        placesScroll.setVisibility(View.GONE);
                        placesEmpty.setText("Tap to allow location metadata access for Places.");
                        placesEmpty.setVisibility(View.VISIBLE);
                    });
                } else {
                    List<Album> places = new PlacesLoader().loadPlaces(requireContext());
                    if (isAdded()) requireActivity().runOnUiThread(() -> {
                        if (!isAdded()) return;
                        bindPlacesSection(places);
                    });
                }
            } catch (Exception e) {
                if (isAdded()) requireActivity().runOnUiThread(() -> {
                    if (!isAdded()) return;
                    progressBar.setVisibility(View.GONE);
                    emptyText.setVisibility(View.VISIBLE);
                    emptyText.setText("Error loading library");
                });
            }
        });
    }

    private void bindSections(List<Album> specialAlbums,
                              List<Album> deviceFolders,
                              List<Album> userAlbums) {
        if (!isAdded()) return;
        LayoutInflater inflater = LayoutInflater.from(requireContext());

        // 1. Special Albums (no header by design, 2-column grid)
        specialList.removeAllViews();
        boolean hasSpecial = specialAlbums != null && !specialAlbums.isEmpty();
        specialList.setVisibility(hasSpecial ? View.VISIBLE : View.GONE);
        specialDivider.setVisibility(hasSpecial ? View.VISIBLE : View.GONE);
        if (hasSpecial) {
            int gapPx = dp(16);
            for (int i = 0; i < specialAlbums.size(); i += 2) {
                LinearLayout row = new LinearLayout(requireContext());
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                );
                row.setLayoutParams(rowParams);

                boolean isLastRow = (i + 2 >= specialAlbums.size());
                View leftTile = createSpecialTile(inflater, row, specialAlbums.get(i), !isLastRow);
                LinearLayout.LayoutParams leftLp = (LinearLayout.LayoutParams) leftTile.getLayoutParams();
                leftLp.setMarginEnd(gapPx / 2);
                leftTile.setLayoutParams(leftLp);
                row.addView(leftTile);

                if (i + 1 < specialAlbums.size()) {
                    View rightTile = createSpecialTile(inflater, row, specialAlbums.get(i + 1), !isLastRow);
                    LinearLayout.LayoutParams rightLp = (LinearLayout.LayoutParams) rightTile.getLayoutParams();
                    rightLp.setMarginStart(gapPx / 2);
                    rightTile.setLayoutParams(rightLp);
                    row.addView(rightTile);
                } else {
                    View spacer = new View(requireContext());
                    LinearLayout.LayoutParams spacerLp = new LinearLayout.LayoutParams(
                            0, 0, 1f
                    );
                    spacerLp.setMarginStart(gapPx / 2);
                    spacer.setLayoutParams(spacerLp);
                    row.addView(spacer);
                }

                specialList.addView(row);
            }
        }

        // 2. Device Folders (horizontal preview carousel)
        foldersList.removeAllViews();
        int folderTotal = deviceFolders != null ? deviceFolders.size() : 0;
        foldersCount.setText(folderTotal > 0 ? String.valueOf(folderTotal) : "");
        if (folderTotal == 0) {
            foldersScroll.setVisibility(View.GONE);
            foldersEmpty.setVisibility(View.VISIBLE);
        } else {
            foldersScroll.setVisibility(View.VISIBLE);
            foldersEmpty.setVisibility(View.GONE);
            int limit = Math.min(folderTotal, PREVIEW_LIMIT);
            for (int i = 0; i < limit; i++) {
                Album album = deviceFolders.get(i);
                View card = inflater.inflate(R.layout.item_library_card, foldersList, false);
                bindPreviewCard(card, album, false);
                foldersList.addView(card);
            }
            View showAllFolders = inflater.inflate(R.layout.item_library_show_all, foldersList, false);
            showAllFolders.setOnClickListener(v -> openSection(LibrarySectionActivity.SECTION_FOLDERS));
            foldersList.addView(showAllFolders);
        }

        // 3. Your Albums (horizontal preview carousel + New album card)
        albumsList.removeAllViews();
        int albumTotal = userAlbums != null ? userAlbums.size() : 0;
        albumsCount.setText(albumTotal > 0 ? String.valueOf(albumTotal) : "");
        albumsScroll.setVisibility(View.VISIBLE);
        albumsEmpty.setVisibility(View.GONE);
        int albumLimit = Math.min(albumTotal, PREVIEW_LIMIT);
        for (int i = 0; i < albumLimit; i++) {
            Album album = userAlbums.get(i);
            View card = inflater.inflate(R.layout.item_library_card, albumsList, false);
            bindPreviewCard(card, album, true);
            albumsList.addView(card);
        }
        View createCard = inflater.inflate(R.layout.item_library_card, albumsList, false);
        bindNewAlbumCard(createCard);
        albumsList.addView(createCard);
        if (albumTotal > 0) {
            View showAllAlbums = inflater.inflate(R.layout.item_library_show_all, albumsList, false);
            showAllAlbums.setOnClickListener(v -> openSection(LibrarySectionActivity.SECTION_USER_ALBUMS));
            albumsList.addView(showAllAlbums);
        }
    }

    private void bindPlacesSection(List<Album> places) {
        if (!isAdded()) return;
        LayoutInflater inflater = LayoutInflater.from(requireContext());
        placesList.removeAllViews();
        int total = places != null ? places.size() : 0;
        placesCount.setText(total > 0 ? String.valueOf(total) : "");
        if (total == 0) {
            placesScroll.setVisibility(View.GONE);
            placesEmpty.setText("No geotagged photos or videos found.");
            placesEmpty.setVisibility(View.VISIBLE);
            return;
        }
        placesScroll.setVisibility(View.VISIBLE);
        placesEmpty.setVisibility(View.GONE);
        int limit = Math.min(total, PREVIEW_LIMIT);
        for (int i = 0; i < limit; i++) {
            Album album = places.get(i);
            View card = inflater.inflate(R.layout.item_library_card, placesList, false);
            bindPreviewCard(card, album, false);
            placesList.addView(card);
        }
        View showAllPlaces = inflater.inflate(R.layout.item_library_show_all, placesList, false);
        showAllPlaces.setOnClickListener(v -> openPlaces());
        placesList.addView(showAllPlaces);
    }

    private View createSpecialTile(LayoutInflater inflater, ViewGroup parent, Album album, boolean showDivider) {
        View tile = inflater.inflate(R.layout.item_library_special_tile, parent, false);
        ImageView icon = tile.findViewById(R.id.specialTileIcon);
        TextView title = tile.findViewById(R.id.specialTileTitle);
        TextView subtitle = tile.findViewById(R.id.specialTileSubtitle);
        View divider = tile.findViewById(R.id.specialTileDivider);

        icon.setImageResource(LibraryAdapter.getSpecialIconRes(album.id));
        title.setText(album.name);
        subtitle.setText(LibraryAdapter.getSpecialSubtitle(album.id));
        divider.setVisibility(showDivider ? View.VISIBLE : View.INVISIBLE);
        tile.setOnClickListener(v -> LibraryAdapter.openAlbum(requireContext(), album));
        return tile;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void bindPreviewCard(View card, Album album, boolean isUserAlbum) {
        ImageView thumb = card.findViewById(R.id.lib_card_thumb);
        ImageView placeholder = card.findViewById(R.id.lib_card_placeholder);
        TextView badge = card.findViewById(R.id.lib_card_badge);
        TextView title = card.findViewById(R.id.lib_card_title);
        TextView subtitle = card.findViewById(R.id.lib_card_subtitle);

        title.setText(album.name);
        subtitle.setText(album.itemCount == 1 ? "1 item" : (album.itemCount + " items"));
        badge.setText(String.valueOf(album.itemCount));
        badge.setVisibility(View.VISIBLE);

        if (album.coverUri != null) {
            thumb.setVisibility(View.VISIBLE);
            placeholder.setVisibility(View.GONE);
            Glide.with(this)
                    .load(album.coverUri)
                    .centerCrop()
                    .format(DecodeFormat.PREFER_RGB_565)
                    .diskCacheStrategy(DiskCacheStrategy.ALL)
                    .skipMemoryCache(false)
                    .dontAnimate()
                    .into(thumb);
        } else {
            thumb.setVisibility(View.GONE);
            placeholder.setVisibility(View.VISIBLE);
            placeholder.setImageResource(R.drawable.ic_gallery);
        }

        card.setOnClickListener(v -> LibraryAdapter.openAlbum(requireContext(), album));

        if (isUserAlbum) {
            card.setOnLongClickListener(v -> {
                long userAlbumId = UserAlbumsDatabase.parseUserAlbumId(album.id);
                if (userAlbumId > 0) {
                    UserAlbumDialogs.showAlbumActionsDialog(requireContext(), userAlbumId, album.name, () -> {
                        SharedMediaPool.notifyMediaChanged();
                        loadLibrary();
                    });
                }
                return true;
            });
        } else {
            card.setOnLongClickListener(null);
        }
    }

    private void bindNewAlbumCard(View card) {
        ImageView thumb = card.findViewById(R.id.lib_card_thumb);
        ImageView placeholder = card.findViewById(R.id.lib_card_placeholder);
        TextView badge = card.findViewById(R.id.lib_card_badge);
        TextView title = card.findViewById(R.id.lib_card_title);
        TextView subtitle = card.findViewById(R.id.lib_card_subtitle);

        thumb.setVisibility(View.GONE);
        badge.setVisibility(View.GONE);
        placeholder.setVisibility(View.VISIBLE);
        placeholder.setImageResource(R.drawable.ic_add);
        int primaryColor = MaterialColors.getColor(card, androidx.appcompat.R.attr.colorPrimary);
        placeholder.setColorFilter(primaryColor);

        title.setText("New album");
        title.setTextColor(primaryColor);
        subtitle.setText("Create a collection");

        card.setOnClickListener(v ->
                UserAlbumDialogs.showCreateDialog(requireContext(), (id, name) -> {
                    SharedMediaPool.notifyMediaChanged();
                    loadLibrary();
                }));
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
