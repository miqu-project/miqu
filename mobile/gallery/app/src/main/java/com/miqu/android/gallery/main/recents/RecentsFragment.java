package com.miqu.android.gallery.main.recents;

import android.app.Activity;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.SharedElementCallback;
import androidx.core.graphics.Insets;
import androidx.core.view.MenuProvider;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.Lifecycle;
import androidx.recyclerview.widget.RecyclerView;

import com.miqu.android.gallery.R;
import com.miqu.android.gallery.galleryview.FloatingDatePillHelper;
import com.miqu.android.gallery.galleryview.GalleryGridController;
import com.miqu.android.gallery.galleryview.GalleryMediaItem;
import com.miqu.android.gallery.galleryview.GalleryPreferences;
import com.miqu.android.gallery.galleryview.GalleryViewAdapter;
import com.miqu.android.gallery.main.mainactivity.MainActivity;
import com.miqu.android.gallery.utils.BatchSelectionController;
import com.miqu.android.gallery.utils.SharedMediaPool;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class RecentsFragment extends Fragment {

    private static final String ALBUM_ID = "recents";

    private GalleryPreferences galleryPreferences;
    private ExecutorService executorService;
    private GalleryGridController gridController;
    private BatchSelectionController batchController;
    private View progressBar;

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        executorService = Executors.newSingleThreadExecutor();
        batchController = new BatchSelectionController(this, executorService, new BatchSelectionController.Host() {
            @Nullable @Override public Activity getActivity() { return RecentsFragment.this.getActivity(); }
            @NonNull @Override public String getAlbumId() { return ALBUM_ID; }
            @NonNull @Override public List<GalleryMediaItem> getCachedMedia() {
                return gridController != null ? gridController.getCachedMedia() : Collections.emptyList();
            }
            @Nullable @Override public GalleryViewAdapter getAdapter() {
                return gridController != null ? gridController.getAdapter() : null;
            }
            @Nullable @Override public View getSnackbarAnchor() { return getView(); }
            @Override public void removeItems(@NonNull List<Uri> uris) {
                if (gridController != null) gridController.removeItemsFromUI(uris);
            }
            @Override public void finishSelection() { RecentsFragment.this.finishSelection(); }
            @Override public boolean isAlive() { return isAdded(); }
        });
    }

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_recents, container, false);

        galleryPreferences = new GalleryPreferences(requireContext());
        RecyclerView recyclerView = view.findViewById(R.id.recycler_view_recents);
        ImageView zoomOverlayInitial = view.findViewById(R.id.zoomOverlayInitial);
        progressBar = view.findViewById(R.id.progressBar);

        gridController = new GalleryGridController(
                (AppCompatActivity) requireActivity(),
                recyclerView,
                zoomOverlayInitial,
                ALBUM_ID,
                executorService,
                new GalleryGridController.Host() {
                    @Override
                    public boolean shouldShowDateHeaders() {
                        return galleryPreferences != null
                                ? galleryPreferences.shouldShowDateHeaders()
                                : GalleryPreferences.DEFAULT_SHOW_DATE_HEADERS;
                    }

                    @Override
                    public boolean isSelectionActive() {
                        return RecentsFragment.this.isSelectionActive();
                    }

                    @Override
                    public boolean isBusy() {
                        return batchController != null && batchController.isBusy();
                    }

                    @Override
                    public boolean isResumedForObserver() {
                        return isResumed();
                    }

                    @Override
                    public void onSelectionChanged(int selectedCount) {
                        if (selectedCount > 0) {
                            if (!isSelectionActive() && getActivity() instanceof MainActivity) {
                                ((MainActivity) getActivity()).startSelectionMode(
                                        selectedCount + " Selected", selectionToolbarCallbacks);
                            } else if (getActivity() instanceof MainActivity) {
                                ((MainActivity) getActivity()).updateSelectionTitle(selectedCount + " Selected");
                            }
                        } else {
                            finishSelection();
                        }
                    }

                    @Override
                    public void onMediaLoaded(boolean isEmpty) {
                        if (isAdded()) requireActivity().invalidateMenu();
                    }

                    @Override
                    public void onMediaRemoved(boolean isEmpty) {
                        if (isAdded()) requireActivity().invalidateMenu();
                    }
                });

        gridController.attachDatePill(new FloatingDatePillHelper.Callback() {
            @Override
            public void onDateChanged(@NonNull String label) {
                if (getActivity() instanceof MainActivity) {
                    ((MainActivity) getActivity()).updateFloatingDatePill(label);
                }
            }

            @Override
            public void onVisibilityChanged(boolean visible) {
                if (getActivity() instanceof MainActivity) {
                    ((MainActivity) getActivity()).setFloatingDatePillVisible(visible);
                }
            }
        });

        setupOptionsMenu();
        setupSharedElementCallback();

        final int appBarHeightPx = getResources().getDimensionPixelSize(R.dimen.main_app_bar_height);
        ViewCompat.setOnApplyWindowInsetsListener(view, (v, insets) -> {
            Insets statusBars = insets.getInsets(WindowInsetsCompat.Type.statusBars());
            int topOffset = statusBars.top + appBarHeightPx;
            recyclerView.setPadding(
                    recyclerView.getPaddingLeft(),
                    topOffset,
                    recyclerView.getPaddingRight(),
                    recyclerView.getPaddingBottom()
            );
            if (progressBar != null && progressBar.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) progressBar.getLayoutParams();
                lp.topMargin = topOffset;
                progressBar.setLayoutParams(lp);
            }
            return insets;
        });

        gridController.registerMediaStoreObserver();
        gridController.loadMedia(progressBar);

        return view;
    }

    private void setupSharedElementCallback() {
        requireActivity().setExitSharedElementCallback(new SharedElementCallback() {
            @Override
            public void onMapSharedElements(List<String> names, Map<String, View> sharedElements) {
                if (!isAdded() || getView() == null || gridController == null) return;
                gridController.mapExitSharedElements(names, sharedElements);
            }
        });
    }

    public int getColumnCount() {
        return gridController != null ? gridController.getCurrentColumns() : GalleryPreferences.DEFAULT_COLUMN_COUNT;
    }

    public void setColumnCount(int newColumns) {
        if (gridController != null) gridController.setColumnCount(newColumns);
    }

    public int getCurrentPosition() {
        return gridController != null ? gridController.getClickedMediaIndex() : -1;
    }

    @Nullable
    public View getSharedView() {
        return gridController != null ? gridController.getSharedView() : null;
    }

    public void handleReenter(int mediaIdx) {
        if (!isAdded() || gridController == null) return;
        gridController.handleReenter(mediaIdx);
    }

    public void reloadMedia() {
        if (gridController != null) gridController.reloadMedia(progressBar);
    }

    @Override
    public void onResume() {
        super.onResume();
        if (gridController != null) gridController.onResume(progressBar);
    }

    @Override
    public void onStop() {
        super.onStop();
        if (gridController != null) gridController.onStop();
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        if (getActivity() != null) {
            getActivity().setExitSharedElementCallback((SharedElementCallback) null);
        }
        if (gridController != null) {
            gridController.release(false);
            gridController = null;
        }
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (executorService != null) executorService.shutdownNow();
        SharedMediaPool.clearPool(ALBUM_ID);
    }

    private void setupOptionsMenu() {
        requireActivity().addMenuProvider(new MenuProvider() {
            @Override
            public void onCreateMenu(@NonNull Menu menu, @NonNull MenuInflater menuInflater) {
                menuInflater.inflate(R.menu.menu_all_fragment, menu);
            }

            @Override
            public void onPrepareMenu(@NonNull Menu menu) {
                MenuItem selectItem = menu.findItem(R.id.action_select);
                if (selectItem != null) {
                    boolean hasMedia = gridController != null && !gridController.getCachedMedia().isEmpty();
                    selectItem.setVisible(!isHidden() && isVisible() && hasMedia);
                }
            }

            @Override
            public boolean onMenuItemSelected(@NonNull MenuItem menuItem) {
                if (menuItem.getItemId() == R.id.action_select && gridController != null) {
                    gridController.getAdapter().enterSelectionMode(null);
                    if (!isSelectionActive() && getActivity() instanceof MainActivity) {
                        ((MainActivity) getActivity()).startSelectionMode("0 Selected", selectionToolbarCallbacks);
                    }
                    return true;
                }
                return false;
            }
        }, getViewLifecycleOwner(), Lifecycle.State.RESUMED);
    }

    @Override
    public void onHiddenChanged(boolean hidden) {
        super.onHiddenChanged(hidden);
        if (isAdded()) requireActivity().invalidateMenu();
    }

    private boolean isSelectionActive() {
        return getActivity() instanceof MainActivity && ((MainActivity) getActivity()).isSelectionModeActive();
    }

    private void finishSelection() {
        if (getActivity() instanceof MainActivity) {
            ((MainActivity) getActivity()).finishSelectionMode();
        }
    }

    private final MainActivity.SelectionToolbarCallbacks selectionToolbarCallbacks =
            new MainActivity.SelectionToolbarCallbacks() {
                @Override public void onConfigureMenu(Menu menu) {}

                @Override
                public boolean onMenuItemClicked(MenuItem item) {
                    return batchController != null && batchController.handleMenuItem(item);
                }

                @Override
                public void onSelectionClosed() {
                    if (gridController != null) gridController.getAdapter().exitSelectionMode();
                }
            };
}
