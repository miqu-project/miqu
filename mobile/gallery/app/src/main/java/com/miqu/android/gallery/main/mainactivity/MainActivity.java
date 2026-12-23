package com.miqu.android.gallery.main.mainactivity;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.animation.PathInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.PopupMenu;
import android.widget.TextView;
import android.widget.Toast;
import android.window.OnBackInvokedDispatcher;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.app.SharedElementCallback;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.GravityCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.fragment.app.Fragment;

import androidx.preference.PreferenceManager;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.transition.ChangeBounds;
import androidx.transition.TransitionManager;

import com.miqu.android.gallery.R;
import com.miqu.android.gallery.about.AboutActivity;
import com.miqu.android.gallery.galleryview.GalleryActivity;
import com.miqu.android.gallery.storage.StorageManagerActivity;
import com.miqu.android.gallery.main.more.MoreFragment;
import com.miqu.android.gallery.main.recents.RecentsFragment;
import com.miqu.android.gallery.main.foldersfragment.Album;
import com.miqu.android.gallery.main.foldersfragment.AlbumLoader;
import com.miqu.android.gallery.main.foldersfragment.FoldersFragment;
import com.miqu.android.gallery.searchactivity.MediaSearch;
import com.miqu.android.gallery.searchactivity.SuggestionAdapter;
import com.miqu.android.gallery.searchactivity.SuggestionAlbumItem;
import com.miqu.android.gallery.searchactivity.SuggestionMapper;
import com.miqu.android.gallery.searchactivity.SuggestionMediaItem;
import com.miqu.android.gallery.settings.SettingsActivity;
import com.miqu.android.gallery.viewers.ViewerActivity;

import com.miqu.android.gallery.utils.SharedMediaPool;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.color.MaterialColors;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity {
    private Fragment recentsFragment = new RecentsFragment();
    private Fragment foldersFragment = new FoldersFragment();
    private Fragment moreFragment = new MoreFragment();

    private boolean isFragmentsAdded = false;


    private FrameLayout fragmentContainer;
    private static final int REQUEST_PERMISSION = 100;

    private static final long SEARCH_DEBOUNCE_MS = 300;

    private View searchOverlay;
    private View searchOverlayBackButton;
    private EditText searchOverlayInput;
    private View searchOverlayClearButton;
    private RecyclerView searchSuggestionsRecycler;
    private boolean isSearchOverlayOpen = false;
    private final Handler searchHandler = new Handler(Looper.getMainLooper());
    private Runnable searchRunnable;
    private SuggestionAdapter suggestionAdapter;
    private List<SuggestionAlbumItem> allAlbumSuggestions = new ArrayList<>();
    private ExecutorService searchExecutor;
    private boolean albumSuggestionsLoaded = false;
    private View selectionTopPillContainer;
    private View selectionCloseButton;
    private TextView selectionCountText;
    private View topFloatingPillsRow;
    private View floatingPillsContent;
    private TextView floatingDatePillText;
    private View viewModePill;
    private boolean isDatePillVisible = false;
    private View selectionBottomSheet;
    private View selectionSheetPeekContainer;
    private BottomSheetBehavior<View> selectionSheetBehavior;
    private int topSystemBarInset = 0;
    private int bottomSystemBarInset = 0;
    private PopupMenu selectionActionMenuHolder;
    private View mainAppBar;
    private ScrollHideTopBarBehavior appBarBehavior;
    private View statusBarScrim;
    private SelectionToolbarCallbacks selectionCallbacks;

    public interface SelectionToolbarCallbacks {
        void onConfigureMenu(Menu menu);
        boolean onMenuItemClicked(MenuItem item);
        void onSelectionClosed();
    }

    private Fragment currentFragment;


    // 🔥 shared element state
    private int clickedPosition = -1;
    private View bottomNavContainer;
    private android.view.ViewGroup floatingNavPill;
    private View floatingSearchButton;
    private View[] navTabs;
    private View[] navIcons;
    private TextView[] navLabels;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_main);


        setupInsets();

        bottomNavContainer = findViewById(R.id.bottom_nav_container);
        floatingNavPill = findViewById(R.id.floating_nav_pill);
        floatingSearchButton = findViewById(R.id.floating_search_button);
        navTabs = new View[]{
                findViewById(R.id.nav_tab_recents),
                findViewById(R.id.nav_tab_folders),
                findViewById(R.id.nav_tab_more)
        };
        navIcons = new View[]{
                findViewById(R.id.nav_icon_recents),
                findViewById(R.id.nav_icon_folders),
                findViewById(R.id.nav_icon_more)
        };
        navLabels = new TextView[]{
                findViewById(R.id.nav_label_recents),
                findViewById(R.id.nav_label_folders),
                findViewById(R.id.nav_label_more)
        };
        setupBottomNav(savedInstanceState);

        fragmentContainer = findViewById(R.id.fragment_container);

        setupSelectionFloatingUI();
        setupSearchOverlay();



        setupBackHandling();
        checkPermission();
    }

    private void setupBottomNav(Bundle savedInstanceState) {

        if (savedInstanceState == null) {
            boolean openFoldersOnStart =
                    PreferenceManager.getDefaultSharedPreferences(this)
                            .getBoolean("pref_folders_on_start", false);

            androidx.fragment.app.FragmentTransaction transaction =
                    getSupportFragmentManager().beginTransaction();

            // Lazy-load only the start tab on cold launch; the other tab is added on first switch.
            if (openFoldersOnStart) {
                transaction.add(R.id.fragment_container, foldersFragment, "FOLDERS");
                currentFragment = foldersFragment;
            } else {
                transaction.add(R.id.fragment_container, recentsFragment, "RECENTS");
                currentFragment = recentsFragment;
            }

            transaction.commit();

            updateFloatingNavSelection(openFoldersOnStart ? 1 : 0, false);
            isFragmentsAdded = true;

        } else {
            // ✅ SAFE restore from saved state
            Fragment f1 = getSupportFragmentManager().findFragmentByTag("RECENTS");
            Fragment f2 = getSupportFragmentManager().findFragmentByTag("FOLDERS");
            Fragment f3 = getSupportFragmentManager().findFragmentByTag("MORE");

            if (f1 != null) recentsFragment = f1;
            if (f2 != null) foldersFragment = f2;
            if (f3 != null) moreFragment = f3;

            // Find currently visible fragment
            currentFragment = getVisibleFragment();

            // ✅ Sync bottom nav UI with visible fragment
            if (currentFragment instanceof RecentsFragment) {
                updateFloatingNavSelection(0, false);
            } else if (currentFragment instanceof FoldersFragment) {
                updateFloatingNavSelection(1, false);
            } else if (currentFragment instanceof MoreFragment) {
                updateFloatingNavSelection(2, false);
            }

            isFragmentsAdded = true;
        }

        if (navTabs != null) {
            for (int i = 0; i < navTabs.length; i++) {
                final int tabIndex = i;
                if (navTabs[i] != null) {
                    navTabs[i].setOnClickListener(v -> {
                        Fragment target = tabIndex == 1 ? foldersFragment
                                : (tabIndex == 2 ? moreFragment : recentsFragment);
                        switchFragment(target);
                        updateFloatingNavSelection(tabIndex, true);
                    });
                }
            }
        }
    }

    private void updateFloatingNavSelection(int activePosition, boolean animate) {
        if (navTabs == null || navIcons == null || navLabels == null) return;
        if (floatingNavPill != null) {
            TransitionManager.endTransitions(floatingNavPill);
            if (animate && floatingNavPill.isLaidOut()) {
                ChangeBounds transition = new ChangeBounds();
                transition.setDuration(170);
                transition.setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f));
                TransitionManager.beginDelayedTransition(floatingNavPill, transition);
            }
        }
        int activeTextColor = MaterialColors.getColor(
                this, com.google.android.material.R.attr.colorOnSecondaryContainer, android.graphics.Color.BLACK);
        int inactiveTextColor = MaterialColors.getColor(
                this, com.google.android.material.R.attr.colorOnSurfaceVariant, android.graphics.Color.GRAY);
        for (int i = 0; i < navTabs.length; i++) {
            boolean isActive = (i == activePosition);
            if (navTabs[i] != null) {
                navTabs[i].setBackgroundResource(isActive
                        ? R.drawable.bg_floating_nav_item_active
                        : R.drawable.bg_floating_nav_item_ripple);
                navTabs[i].setSelected(isActive);
            }
            if (navIcons[i] != null) {
                navIcons[i].animate().cancel();
                navIcons[i].setAlpha(1f);
                navIcons[i].setVisibility(isActive ? View.VISIBLE : View.GONE);
            }
            if (navLabels[i] != null) {
                navLabels[i].setTextColor(isActive ? activeTextColor : inactiveTextColor);
            }
        }
    }
    // 🔥 return transition handler
    @Override
    public void onActivityReenter(int resultCode, Intent data) {
        super.onActivityReenter(resultCode, data);
        if (data == null) return;

        // This is the mediaIndex (photo index) returned by ViewerActivity
        int position = data.getIntExtra("RETURN_POSITION", -1);
        if (position == -1) return;

        if (currentFragment instanceof RecentsFragment) {
            // RecentsFragment will now internally translate this into the adapter position
            ((RecentsFragment) currentFragment).handleReenter(position);
        }
    }

    // ------------------------
    // UI SETUP
    // ------------------------

    private void setupInsets() {

        final int baseBottomNavMargin = Math.round(6 * getResources().getDisplayMetrics().density);
        final int baseSelectionTopMargin = Math.round(3 * getResources().getDisplayMetrics().density);
        final int baseSearchPad = Math.round(10 * getResources().getDisplayMetrics().density);
        final int scrimFadePx = Math.round(14 * getResources().getDisplayMetrics().density);
        mainAppBar = findViewById(R.id.main_app_bar);
        if (mainAppBar != null && mainAppBar.getLayoutParams() instanceof androidx.coordinatorlayout.widget.CoordinatorLayout.LayoutParams) {
            appBarBehavior = new ScrollHideTopBarBehavior(this::syncDatePillPosition);
            ((androidx.coordinatorlayout.widget.CoordinatorLayout.LayoutParams) mainAppBar.getLayoutParams())
                    .setBehavior(appBarBehavior);
        }
        View bottomNavContainerView = findViewById(R.id.bottom_nav_container);
        topFloatingPillsRow = findViewById(R.id.top_floating_pills_row);
        View selectionTopPillView = findViewById(R.id.selection_top_pill_container);
        View selectionBottomSheetView = findViewById(R.id.selection_bottom_sheet);
        View searchOverlayView = findViewById(R.id.search_overlay);
        View searchSuggestionsView = findViewById(R.id.search_suggestions_recycler);
        statusBarScrim = findViewById(R.id.status_bar_scrim);
        if (statusBarScrim != null) {
            int bgColor = MaterialColors.getColor(
                    statusBarScrim, android.R.attr.colorBackground, android.graphics.Color.BLACK);
            int topAlpha = androidx.core.graphics.ColorUtils.setAlphaComponent(bgColor, 220);
            int midAlpha = androidx.core.graphics.ColorUtils.setAlphaComponent(bgColor, 140);
            statusBarScrim.setBackground(new android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{topAlpha, midAlpha, android.graphics.Color.TRANSPARENT}
            ));
        }
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            Insets imeInsets = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime());
            v.setPadding(systemBars.left, 0, systemBars.right, 0);
            topSystemBarInset = systemBars.top;
            if (mainAppBar != null) {
                mainAppBar.setPadding(0, systemBars.top, 0, 0);
            }
            if (statusBarScrim != null) {
                android.view.ViewGroup.LayoutParams scrimLp = statusBarScrim.getLayoutParams();
                scrimLp.height = systemBars.top + scrimFadePx;
                statusBarScrim.setLayoutParams(scrimLp);
            }
            if (topFloatingPillsRow != null && topFloatingPillsRow.getLayoutParams() instanceof android.view.ViewGroup.MarginLayoutParams) {
                android.view.ViewGroup.MarginLayoutParams lp =
                        (android.view.ViewGroup.MarginLayoutParams) topFloatingPillsRow.getLayoutParams();
                lp.topMargin = baseSelectionTopMargin + systemBars.top;
                topFloatingPillsRow.setLayoutParams(lp);
            }
            if (selectionTopPillView != null && selectionTopPillView.getLayoutParams() instanceof android.view.ViewGroup.MarginLayoutParams) {
                android.view.ViewGroup.MarginLayoutParams lp =
                        (android.view.ViewGroup.MarginLayoutParams) selectionTopPillView.getLayoutParams();
                lp.topMargin = baseSelectionTopMargin + systemBars.top;
                selectionTopPillView.setLayoutParams(lp);
            }
            bottomSystemBarInset = systemBars.bottom;
            if (selectionBottomSheetView != null) {
                int baseBottomPad = Math.round(8 * getResources().getDisplayMetrics().density);
                selectionBottomSheetView.setPadding(0, 0, 0, systemBars.bottom + baseBottomPad);
                updateSelectionSheetPeekHeight();
            }
            if (searchOverlayView != null) {
                searchOverlayView.setPadding(0, systemBars.top, 0, 0);
            }
            if (searchSuggestionsView != null) {
                searchSuggestionsView.setPadding(
                        baseSearchPad,
                        baseSearchPad,
                        baseSearchPad,
                        Math.max(systemBars.bottom, imeInsets.bottom) + baseSearchPad
                );
            }
            if (bottomNavContainerView != null && bottomNavContainerView.getLayoutParams() instanceof android.view.ViewGroup.MarginLayoutParams) {
                android.view.ViewGroup.MarginLayoutParams lp =
                        (android.view.ViewGroup.MarginLayoutParams) bottomNavContainerView.getLayoutParams();
                lp.bottomMargin = baseBottomNavMargin + systemBars.bottom;
                bottomNavContainerView.setLayoutParams(lp);
            }
            if (mainAppBar != null) {
                mainAppBar.post(this::syncDatePillPosition);
            }
            return insets;
        });

    }


    private void switchFragment(Fragment targetFragment) {
        if (currentFragment == targetFragment) return;
        if (targetFragment == null) return;
        if (isSelectionModeActive()) finishSelectionMode();
        slideUpBottomNav();
        if (mainAppBar != null && appBarBehavior != null && !isSelectionModeActive()) {
            appBarBehavior.show(mainAppBar);
        }

        androidx.fragment.app.FragmentTransaction transaction =
                getSupportFragmentManager().beginTransaction();

        for (Fragment fragment : getSupportFragmentManager().getFragments()) {
            if (fragment != null && fragment != targetFragment && fragment.isAdded() && !fragment.isHidden()) {
                transaction.hide(fragment);
            }
        }

        if (!targetFragment.isAdded()) {
            String tag = targetFragment == foldersFragment ? "FOLDERS"
                    : (targetFragment == moreFragment ? "MORE" : "RECENTS");
            transaction.add(R.id.fragment_container, targetFragment, tag);
        } else {
            transaction.show(targetFragment);
        }
        transaction.commit();

        currentFragment = targetFragment;
        isFragmentsAdded = true;
        if (!(targetFragment instanceof RecentsFragment)) {
            setFloatingDatePillVisible(false);
        }
    }
    private Fragment getVisibleFragment() {
        // Note: during onCreate() after recreation, fragment.isVisible() is false because
        // views are not yet attached to a window; check isAdded() && !isHidden() instead.
        for (Fragment fragment : getSupportFragmentManager().getFragments()) {
            if (fragment != null && fragment.isAdded() && !fragment.isHidden()) {
                return fragment;
            }
        }
        return null;
    }


    private void checkPermission() {

        List<String> permissions = new ArrayList<>();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            boolean hasPartial = ContextCompat.checkSelfPermission(this,
                    Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED;
            boolean hasImages = ContextCompat.checkSelfPermission(this,
                    Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED;
            boolean hasVideo = ContextCompat.checkSelfPermission(this,
                    Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED;
            if (!hasPartial && (!hasImages || !hasVideo)) {
                permissions.add(Manifest.permission.READ_MEDIA_IMAGES);
                permissions.add(Manifest.permission.READ_MEDIA_VIDEO);
                permissions.add(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED);
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {

            if (ContextCompat.checkSelfPermission(this,
                    Manifest.permission.READ_MEDIA_IMAGES) != PackageManager.PERMISSION_GRANTED) {
                permissions.add(Manifest.permission.READ_MEDIA_IMAGES);
            }

            if (ContextCompat.checkSelfPermission(this,
                    Manifest.permission.READ_MEDIA_VIDEO) != PackageManager.PERMISSION_GRANTED) {
                permissions.add(Manifest.permission.READ_MEDIA_VIDEO);
            }

        } else {

            if (ContextCompat.checkSelfPermission(this,
                    Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                permissions.add(Manifest.permission.READ_EXTERNAL_STORAGE);
            }
        }

        if (!permissions.isEmpty()) {
            ActivityCompat.requestPermissions(this,
                    permissions.toArray(new String[0]),
                    REQUEST_PERMISSION);
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (searchRunnable != null) {
            searchHandler.removeCallbacks(searchRunnable);
        }
        if (searchExecutor != null && !searchExecutor.isShutdown()) {
            searchExecutor.shutdown();
        }
    }

    private void setupSearchOverlay() {
        searchOverlay = findViewById(R.id.search_overlay);
        searchOverlayBackButton = findViewById(R.id.search_overlay_back_button);
        searchOverlayInput = findViewById(R.id.search_overlay_input);
        searchOverlayClearButton = findViewById(R.id.search_overlay_clear_button);
        searchSuggestionsRecycler = findViewById(R.id.search_suggestions_recycler);
        searchExecutor = Executors.newSingleThreadExecutor();

        if (searchSuggestionsRecycler != null) {
            searchSuggestionsRecycler.setLayoutManager(new GridLayoutManager(this, 3));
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
            searchSuggestionsRecycler.setAdapter(suggestionAdapter);
        }

        if (floatingSearchButton != null) {
            floatingSearchButton.setOnClickListener(v -> showSearchOverlay());
        }
        if (searchOverlayBackButton != null) {
            searchOverlayBackButton.setOnClickListener(v -> hideSearchOverlay());
        }
        if (searchOverlayClearButton != null) {
            searchOverlayClearButton.setOnClickListener(v -> {
                if (searchOverlayInput != null) {
                    searchOverlayInput.setText("");
                    searchOverlayInput.requestFocus();
                    showKeyboard(searchOverlayInput);
                }
            });
        }
        if (searchOverlayInput != null) {
            searchOverlayInput.addTextChangedListener(new TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

                @Override
                public void onTextChanged(CharSequence s, int start, int before, int count) {
                    String query = s != null ? s.toString().trim() : "";
                    if (searchOverlayClearButton != null) {
                        searchOverlayClearButton.setVisibility(
                                s != null && s.length() > 0 ? View.VISIBLE : View.GONE);
                    }
                    if (searchRunnable != null) {
                        searchHandler.removeCallbacks(searchRunnable);
                    }
                    searchRunnable = () -> performSearch(query);
                    searchHandler.postDelayed(searchRunnable, SEARCH_DEBOUNCE_MS);
                }

                @Override
                public void afterTextChanged(Editable s) {}
            });
            searchOverlayInput.setOnEditorActionListener((v, actionId, event) -> {
                if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                    String query = searchOverlayInput.getText() != null
                            ? searchOverlayInput.getText().toString().trim()
                            : "";
                    if (searchRunnable != null) {
                        searchHandler.removeCallbacks(searchRunnable);
                    }
                    performSearch(query);
                    hideKeyboard();
                    return true;
                }
                return false;
            });
        }
    }

    private void showSearchOverlay() {
        if (searchOverlay == null) return;
        isSearchOverlayOpen = true;
        String currentText = searchOverlayInput != null && searchOverlayInput.getText() != null
                ? searchOverlayInput.getText().toString()
                : "";
        if (searchOverlayClearButton != null) {
            searchOverlayClearButton.setVisibility(currentText.isEmpty() ? View.GONE : View.VISIBLE);
        }
        loadAlbumSuggestionsIfNeeded();

        searchOverlay.animate().cancel();
        float startX = searchOverlay.getWidth() > 0
                ? searchOverlay.getWidth()
                : getResources().getDisplayMetrics().widthPixels;
        searchOverlay.setTranslationX(startX);
        searchOverlay.setAlpha(0.92f);
        searchOverlay.setVisibility(View.VISIBLE);
        searchOverlay.animate()
                .translationX(0f)
                .alpha(1f)
                .setDuration(240)
                .setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f))
                .withEndAction(() -> {
                    if (isSearchOverlayOpen && searchOverlayInput != null) {
                        searchOverlayInput.requestFocus();
                        searchOverlayInput.setSelection(searchOverlayInput.getText().length());
                        showKeyboard(searchOverlayInput);
                    }
                })
                .start();
    }

    private void hideSearchOverlay() {
        if (searchOverlay == null || !isSearchOverlayOpen) return;
        isSearchOverlayOpen = false;
        hideKeyboard();
        searchOverlay.animate().cancel();
        float endX = searchOverlay.getWidth() > 0
                ? searchOverlay.getWidth()
                : getResources().getDisplayMetrics().widthPixels;
        searchOverlay.animate()
                .translationX(endX)
                .alpha(0.9f)
                .setDuration(190)
                .setInterpolator(new PathInterpolator(0.4f, 0f, 1f, 1f))
                .withEndAction(() -> {
                    if (!isSearchOverlayOpen && searchOverlay != null) {
                        searchOverlay.setVisibility(View.GONE);
                        searchOverlay.setTranslationX(0f);
                        searchOverlay.setAlpha(1f);
                    }
                })
                .start();
    }

    private void loadAlbumSuggestionsIfNeeded() {
        if (albumSuggestionsLoaded || searchExecutor == null || searchExecutor.isShutdown()) return;
        albumSuggestionsLoaded = true;
        searchExecutor.execute(() -> {
            boolean showFolders = PreferenceManager.getDefaultSharedPreferences(this)
                    .getBoolean("pref_show_folders_in_search", false);
            if (!showFolders) return;

            List<Album> albums = new AlbumLoader().getRegularAlbums(this);
            List<SuggestionAlbumItem> suggestions = SuggestionMapper.fromAlbums(albums);
            allAlbumSuggestions = suggestions;

            runOnUiThread(() -> {
                String query = searchOverlayInput != null && searchOverlayInput.getText() != null
                        ? searchOverlayInput.getText().toString().trim()
                        : "";
                if (query.isEmpty() && suggestionAdapter != null) {
                    suggestionAdapter.submitList(new ArrayList<>(allAlbumSuggestions));
                }
            });
        });
    }

    private void performSearch(String query) {
        if (suggestionAdapter == null) return;
        if (query.isEmpty()) {
            suggestionAdapter.submitList(new ArrayList<>(allAlbumSuggestions));
            return;
        }
        if (searchExecutor == null || searchExecutor.isShutdown()) return;
        searchExecutor.execute(() -> {
            List<Object> results = new ArrayList<>();
            String lower = query.toLowerCase();
            for (SuggestionAlbumItem item : allAlbumSuggestions) {
                if (item.albumName != null && item.albumName.toLowerCase().contains(lower)) {
                    results.add(item);
                }
            }
            results.addAll(MediaSearch.searchImages(this, query));
            results.addAll(MediaSearch.searchVideos(this, query));
            runOnUiThread(() -> {
                if (suggestionAdapter != null) {
                    suggestionAdapter.submitList(results);
                }
            });
        });
    }

    private void showKeyboard(View target) {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null && target != null) {
            imm.showSoftInput(target, InputMethodManager.SHOW_IMPLICIT);
        }
    }

    private void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        View focus = getCurrentFocus();
        if (imm != null && focus != null) {
            imm.hideSoftInputFromWindow(focus.getWindowToken(), 0);
            focus.clearFocus();
        }
    }

    private void setupBackHandling() {

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {

            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                    this::handleBack
            );

        } else {

            getOnBackPressedDispatcher().addCallback(this,
                    new OnBackPressedCallback(true) {
                        @Override
                        public void handleOnBackPressed() {
                            handleBack();
                        }
                    });
        }
    }
    private void handleBack() {
        if (isSearchOverlayOpen) {
            hideSearchOverlay();
            return;
        }
        if (isSelectionModeActive()) {
            if (selectionSheetBehavior != null
                    && selectionSheetBehavior.getState() == BottomSheetBehavior.STATE_EXPANDED) {
                selectionSheetBehavior.setState(BottomSheetBehavior.STATE_COLLAPSED);
                return;
            }
            finishSelectionMode();
            return;
        }

        finish(); // normal back behavior
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);

        if (requestCode == REQUEST_PERMISSION) {
            boolean allGranted = true;
            for (int result : grantResults) {
                if (result != PackageManager.PERMISSION_GRANTED) {
                    allGranted = false;
                    break;
                }
            }

            if (!allGranted) {
                Toast.makeText(this, "Media permission is needed to display your photos and videos", Toast.LENGTH_SHORT).show();
            } else {
                if (recentsFragment instanceof RecentsFragment && recentsFragment.isAdded()) {
                    ((RecentsFragment) recentsFragment).reloadMedia();
                }
                if (foldersFragment instanceof FoldersFragment && foldersFragment.isAdded()) {
                    ((FoldersFragment) foldersFragment).reloadAlbums();
                }
            }
            // Fragments will refresh when they become visible
        }
    }
    private void slideUpBottomNav() {
        if (bottomNavContainer == null) return;
        android.view.ViewGroup.LayoutParams lp = bottomNavContainer.getLayoutParams();
        if (lp instanceof androidx.coordinatorlayout.widget.CoordinatorLayout.LayoutParams) {
            androidx.coordinatorlayout.widget.CoordinatorLayout.Behavior<?> behavior =
                    ((androidx.coordinatorlayout.widget.CoordinatorLayout.LayoutParams) lp).getBehavior();
            if (behavior instanceof com.google.android.material.behavior.HideBottomViewOnScrollBehavior) {
                @SuppressWarnings("unchecked")
                com.google.android.material.behavior.HideBottomViewOnScrollBehavior<android.view.View> hideBehavior =
                        (com.google.android.material.behavior.HideBottomViewOnScrollBehavior<android.view.View>) behavior;
                hideBehavior.slideUp(bottomNavContainer);
            }
        }
    }

    @Override
    protected void onPostResume() {
        super.onPostResume();
    }
    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
    }
    private void setupSelectionFloatingUI() {
        floatingPillsContent = findViewById(R.id.floating_pills_content);
        floatingDatePillText = findViewById(R.id.floating_date_pill_text);
        viewModePill = findViewById(R.id.view_mode_pill);
        if (viewModePill != null) {
            viewModePill.setOnClickListener(this::showViewModeMenu);
        }
        selectionTopPillContainer = findViewById(R.id.selection_top_pill_container);
        selectionCountText = findViewById(R.id.selection_count_text);
        selectionBottomSheet = findViewById(R.id.selection_bottom_sheet);
        selectionSheetPeekContainer = findViewById(R.id.selection_sheet_peek_container);

        if (selectionBottomSheet != null) {
            selectionSheetBehavior = BottomSheetBehavior.from(selectionBottomSheet);
            selectionSheetBehavior.setHideable(true);
            selectionSheetBehavior.setFitToContents(true);
            selectionSheetBehavior.setState(BottomSheetBehavior.STATE_HIDDEN);
            selectionSheetBehavior.addBottomSheetCallback(new BottomSheetBehavior.BottomSheetCallback() {
                @Override
                public void onStateChanged(@NonNull View bottomSheet, int newState) {
                    if (newState == BottomSheetBehavior.STATE_HIDDEN && isSelectionModeActive()) {
                        finishSelectionMode();
                    }
                }

                @Override
                public void onSlide(@NonNull View bottomSheet, float slideOffset) {}
            });
            updateSelectionSheetPeekHeight();
        }

        selectionCloseButton = findViewById(R.id.selection_close_button);
        if (selectionCloseButton != null) {
            selectionCloseButton.setOnClickListener(v -> finishSelectionMode());
        }
        bindSelectionAction(R.id.selection_action_share, R.id.action_share);
        bindSelectionAction(R.id.selection_action_favourite, R.id.action_favourite);
        bindSelectionAction(R.id.selection_action_vault, R.id.action_move_to_vault);
        bindSelectionAction(R.id.selection_action_trash, R.id.action_trash);
        bindSelectionAction(R.id.selection_action_move_to_folder, R.id.action_move_to_folder);
        bindSelectionAction(R.id.selection_action_copy_to_folder, R.id.action_copy_to_folder);
        bindSelectionAction(R.id.selection_action_select_all, R.id.action_select_all);
        bindSelectionAction(R.id.selection_action_delete_from_device, R.id.action_delete_from_device);
    }

    private void bindSelectionAction(int viewId, int menuItemId) {
        View v = findViewById(viewId);
        if (v != null) {
            v.setOnClickListener(view -> dispatchSelectionAction(menuItemId));
        }
    }

    private void updateSelectionSheetPeekHeight() {
        if (selectionSheetBehavior == null || selectionSheetPeekContainer == null) return;
        selectionSheetPeekContainer.post(() -> {
            if (selectionSheetBehavior == null || selectionSheetPeekContainer == null) return;
            int peek = selectionSheetPeekContainer.getHeight();
            if (peek <= 0) {
                selectionSheetPeekContainer.measure(
                        View.MeasureSpec.makeMeasureSpec(
                                selectionBottomSheet != null && selectionBottomSheet.getWidth() > 0
                                        ? selectionBottomSheet.getWidth()
                                        : getResources().getDisplayMetrics().widthPixels,
                                View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                );
                peek = selectionSheetPeekContainer.getMeasuredHeight();
            }
            if (peek > 0) {
                selectionSheetBehavior.setPeekHeight(peek + bottomSystemBarInset, false);
            }
        });
    }

    private void rebuildSelectionActionMenu() {
        if (selectionBottomSheet == null) return;
        PopupMenu holder = new PopupMenu(this, selectionBottomSheet);
        holder.getMenuInflater().inflate(R.menu.menu_gallery_activity_action_mode, holder.getMenu());
        if (selectionCallbacks != null) {
            selectionCallbacks.onConfigureMenu(holder.getMenu());
        }
        selectionActionMenuHolder = holder;
        syncActionVisibility(R.id.selection_action_share, R.id.action_share);
        syncActionVisibility(R.id.selection_action_favourite, R.id.action_favourite);
        syncActionVisibility(R.id.selection_action_vault, R.id.action_move_to_vault);
        syncActionVisibility(R.id.selection_action_trash, R.id.action_trash);
        syncActionVisibility(R.id.selection_action_move_to_folder, R.id.action_move_to_folder);
        syncActionVisibility(R.id.selection_action_copy_to_folder, R.id.action_copy_to_folder);
        syncActionVisibility(R.id.selection_action_select_all, R.id.action_select_all);
        syncActionVisibility(R.id.selection_action_delete_from_device, R.id.action_delete_from_device);
    }

    private void syncActionVisibility(int viewId, int menuItemId) {
        View view = findViewById(viewId);
        if (view == null || selectionActionMenuHolder == null) return;
        MenuItem item = selectionActionMenuHolder.getMenu().findItem(menuItemId);
        view.setVisibility(item != null && item.isVisible() ? View.VISIBLE : View.GONE);
    }

    private void dispatchSelectionAction(int itemId) {
        if (selectionCallbacks == null) return;
        if (selectionActionMenuHolder == null) {
            rebuildSelectionActionMenu();
        }
        if (selectionActionMenuHolder == null) return;
        MenuItem item = selectionActionMenuHolder.getMenu().findItem(itemId);
        if (item != null) {
            selectionCallbacks.onMenuItemClicked(item);
        }
    }

    private void showViewModeMenu(View anchor) {
        if (!(recentsFragment instanceof RecentsFragment) || !recentsFragment.isAdded()) return;
        RecentsFragment rf = (RecentsFragment) recentsFragment;
        int current = rf.getColumnCount();

        PopupMenu popup = new PopupMenu(this, anchor);
        Menu menu = popup.getMenu();
        menu.add(0, com.miqu.android.gallery.galleryview.GalleryPreferences.MODE_COMFORTABLE, 0, "Comfortable")
                .setCheckable(true)
                .setChecked(current == com.miqu.android.gallery.galleryview.GalleryPreferences.MODE_COMFORTABLE);
        menu.add(0, com.miqu.android.gallery.galleryview.GalleryPreferences.MODE_DAY, 1, "Day")
                .setCheckable(true)
                .setChecked(current == com.miqu.android.gallery.galleryview.GalleryPreferences.MODE_DAY);
        menu.add(0, com.miqu.android.gallery.galleryview.GalleryPreferences.MODE_MONTH, 2, "Month")
                .setCheckable(true)
                .setChecked(current == com.miqu.android.gallery.galleryview.GalleryPreferences.MODE_MONTH);
        menu.setGroupCheckable(0, true, true);

        popup.setOnMenuItemClickListener(item -> {
            rf.setColumnCount(item.getItemId());
            return true;
        });
        popup.show();
    }

    public void updateFloatingDatePill(@NonNull String dateLabel) {
        if (floatingDatePillText != null) {
            floatingDatePillText.setText(dateLabel);
        }
    }

    private int getExpandedBarContentHeight() {
        int barHeight = mainAppBar != null ? mainAppBar.getHeight() : 0;
        if (barHeight <= 0) {
            barHeight = topSystemBarInset + getResources().getDimensionPixelSize(R.dimen.main_app_bar_height);
        }
        return Math.max(0, barHeight - topSystemBarInset);
    }

    private float getDatePillBaseTranslationY() {
        if (isSelectionModeActive() || mainAppBar == null || mainAppBar.getVisibility() != View.VISIBLE) {
            return 0f;
        }
        return Math.max(0f, getExpandedBarContentHeight() + mainAppBar.getTranslationY());
    }

    private void syncDatePillPosition() {
        if (topFloatingPillsRow == null) return;
        float targetY = getDatePillBaseTranslationY();
        topFloatingPillsRow.animate().cancel();
        topFloatingPillsRow.setTranslationY(targetY);
    }

    public void setFloatingDatePillVisible(boolean visible) {
        if (floatingPillsContent == null || isDatePillVisible == visible) return;
        isDatePillVisible = visible;
        com.miqu.android.gallery.galleryview.FloatingDatePillHelper.animatePill(floatingPillsContent, visible);
    }

    public boolean isSelectionModeActive() {
        return selectionCallbacks != null;
    }

    public void startSelectionMode(@NonNull String title, @NonNull SelectionToolbarCallbacks callbacks) {
        selectionCallbacks = callbacks;
        if (selectionCountText != null) {
            selectionCountText.setText(title);
        }
        rebuildSelectionActionMenu();
        updateSelectionSheetPeekHeight();

        float offsetPx = 20 * getResources().getDisplayMetrics().density;
        PathInterpolator enterInterp = new PathInterpolator(0.2f, 0f, 0f, 1f);

        if (selectionTopPillContainer != null) {
            selectionTopPillContainer.animate().cancel();
            selectionTopPillContainer.setTranslationY(-offsetPx);
            selectionTopPillContainer.setAlpha(0f);
            selectionTopPillContainer.setVisibility(View.VISIBLE);
            selectionTopPillContainer.animate()
                    .translationY(0f)
                    .alpha(1f)
                    .setDuration(180)
                    .setInterpolator(enterInterp)
                    .start();
        }

        if (mainAppBar != null) {
            if (appBarBehavior != null) appBarBehavior.setLockedHidden(true);
            mainAppBar.animate().cancel();
            mainAppBar.animate()
                    .translationY(-Math.max(offsetPx, mainAppBar.getHeight()))
                    .alpha(0f)
                    .setDuration(130)
                    .withEndAction(() -> {
                        if (isSelectionModeActive() && mainAppBar != null) {
                            mainAppBar.setVisibility(View.GONE);
                        }
                    })
                    .start();
        }
        if (topFloatingPillsRow != null) {
            topFloatingPillsRow.animate().cancel();
            topFloatingPillsRow.animate()
                    .translationY(0f)
                    .setDuration(160)
                    .setInterpolator(enterInterp)
                    .start();
        }

        if (bottomNavContainer != null) {
            bottomNavContainer.animate().cancel();
            bottomNavContainer.animate()
                    .translationY(offsetPx)
                    .alpha(0f)
                    .setDuration(130)
                    .withEndAction(() -> {
                        if (isSelectionModeActive() && bottomNavContainer != null) {
                            bottomNavContainer.setVisibility(View.GONE);
                        }
                    })
                    .start();
        }

        if (selectionSheetBehavior != null) {
            selectionSheetBehavior.setState(BottomSheetBehavior.STATE_COLLAPSED);
        }
    }

    public void updateSelectionTitle(@NonNull String title) {
        if (selectionCountText != null) {
            selectionCountText.setText(title);
        }
    }

    public void finishSelectionMode() {
        if (selectionCallbacks == null) return;
        SelectionToolbarCallbacks cb = selectionCallbacks;
        selectionCallbacks = null;
        selectionActionMenuHolder = null;

        float offsetPx = 20 * getResources().getDisplayMetrics().density;
        PathInterpolator exitInterp = new PathInterpolator(0.4f, 0f, 1f, 1f);

        if (selectionTopPillContainer != null) {
            selectionTopPillContainer.animate().cancel();
            selectionTopPillContainer.animate()
                    .translationY(-offsetPx)
                    .alpha(0f)
                    .setDuration(140)
                    .setInterpolator(exitInterp)
                    .withEndAction(() -> {
                        if (!isSelectionModeActive() && selectionTopPillContainer != null) {
                            selectionTopPillContainer.setVisibility(View.GONE);
                            selectionTopPillContainer.setTranslationY(0f);
                            selectionTopPillContainer.setAlpha(1f);
                        }
                    })
                    .start();
        }

        if (mainAppBar != null) {
            if (appBarBehavior != null) appBarBehavior.setLockedHidden(false);
            mainAppBar.animate().cancel();
            mainAppBar.setVisibility(View.VISIBLE);
            mainAppBar.setTranslationY(-offsetPx);
            mainAppBar.setAlpha(0f);
            mainAppBar.animate()
                    .translationY(0f)
                    .alpha(1f)
                    .setDuration(180)
                    .setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f))
                    .start();
        }
        if (topFloatingPillsRow != null) {
            float targetY = getExpandedBarContentHeight();
            topFloatingPillsRow.animate().cancel();
            topFloatingPillsRow.animate()
                    .translationY(targetY)
                    .setDuration(180)
                    .setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f))
                    .start();
        }

        if (selectionSheetBehavior != null
                && selectionSheetBehavior.getState() != BottomSheetBehavior.STATE_HIDDEN) {
            selectionSheetBehavior.setState(BottomSheetBehavior.STATE_HIDDEN);
        }

        if (bottomNavContainer != null) {
            bottomNavContainer.animate().cancel();
            bottomNavContainer.setVisibility(View.VISIBLE);
            bottomNavContainer.setTranslationY(offsetPx);
            bottomNavContainer.setAlpha(0f);
            slideUpBottomNav();
            bottomNavContainer.animate()
                    .translationY(0f)
                    .alpha(1f)
                    .setDuration(180)
                    .setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f))
                    .start();
        }

        cb.onSelectionClosed();
    }

    /**
     * Translates the overlay AppBar out on scroll-down and back in on scroll-up without
     * affecting {@code fragment_container} layout bounds (zero RecyclerView shift).
     */
    private static class ScrollHideTopBarBehavior extends androidx.coordinatorlayout.widget.CoordinatorLayout.Behavior<View> {
        private final Runnable onTranslationChanged;
        private boolean lockedHidden = false;

        ScrollHideTopBarBehavior(@NonNull Runnable onTranslationChanged) {
            this.onTranslationChanged = onTranslationChanged;
        }

        void setLockedHidden(boolean lockedHidden) {
            this.lockedHidden = lockedHidden;
        }

        void show(@NonNull View child) {
            if (lockedHidden) return;
            child.animate().cancel();
            child.setVisibility(View.VISIBLE);
            child.animate()
                    .translationY(0f)
                    .alpha(1f)
                    .setDuration(180)
                    .setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f))
                    .setUpdateListener(a -> onTranslationChanged.run())
                    .start();
        }

        @Override
        public boolean onStartNestedScroll(
                @NonNull androidx.coordinatorlayout.widget.CoordinatorLayout coordinatorLayout,
                @NonNull View child,
                @NonNull View directTargetChild,
                @NonNull View target,
                int axes,
                int type) {
            return !lockedHidden && (axes & ViewCompat.SCROLL_AXIS_VERTICAL) != 0;
        }

        @Override
        public void onNestedScroll(
                @NonNull androidx.coordinatorlayout.widget.CoordinatorLayout coordinatorLayout,
                @NonNull View child,
                @NonNull View target,
                int dxConsumed,
                int dyConsumed,
                int dxUnconsumed,
                int dyUnconsumed,
                int type,
                @NonNull int[] consumed) {
            if (lockedHidden || dyConsumed == 0) return;
            int maxShift = child.getHeight();
            if (maxShift <= 0) return;
            float targetY = Math.max(-maxShift, Math.min(0f, child.getTranslationY() - dyConsumed));
            if (targetY != child.getTranslationY()) {
                child.animate().cancel();
                child.setTranslationY(targetY);
                onTranslationChanged.run();
            }
        }
    }
}
























