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
import com.miqu.android.gallery.main.library.Album;
import com.miqu.android.gallery.main.library.AlbumLoader;
import com.miqu.android.gallery.main.library.LibraryFragment;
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
    private Fragment libraryFragment = new LibraryFragment();
    private Fragment moreFragment = new MoreFragment();

    private boolean isFragmentsAdded = false;


    private FrameLayout fragmentContainer;
    private static final int REQUEST_PERMISSION = 100;

    private SearchOverlayController searchOverlayController;
    private SelectionSheetController selectionSheetController;
    private OnBackPressedCallback backCallback;
    private View topFloatingPillsRow;
    private View floatingPillsContent;
    private TextView floatingDatePillText;
    private View viewModePill;
    private boolean isDatePillVisible = false;
    private int topSystemBarInset = 0;
    private View mainAppBar;
    private ScrollHideTopBarBehavior appBarBehavior;
    private View statusBarScrim;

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
                findViewById(R.id.nav_tab_library),
                findViewById(R.id.nav_tab_more)
        };
        navIcons = new View[]{
                findViewById(R.id.nav_icon_recents),
                findViewById(R.id.nav_icon_library),
                findViewById(R.id.nav_icon_more)
        };
        navLabels = new TextView[]{
                findViewById(R.id.nav_label_recents),
                findViewById(R.id.nav_label_library),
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
            androidx.fragment.app.FragmentTransaction transaction =
                    getSupportFragmentManager().beginTransaction();

            // Lazy-load only the start tab (Recents) on cold launch; other tabs are added on first switch.
            transaction.add(R.id.fragment_container, recentsFragment, "RECENTS");
            currentFragment = recentsFragment;

            transaction.commit();

            updateFloatingNavSelection(0, false);
            isFragmentsAdded = true;

        } else {
            // ✅ SAFE restore from saved state
            Fragment f1 = getSupportFragmentManager().findFragmentByTag("RECENTS");
            Fragment f2 = getSupportFragmentManager().findFragmentByTag("LIBRARY");
            Fragment f3 = getSupportFragmentManager().findFragmentByTag("MORE");

            if (f1 != null) recentsFragment = f1;
            if (f2 != null) libraryFragment = f2;
            if (f3 != null) moreFragment = f3;

            // Find currently visible fragment
            currentFragment = getVisibleFragment();

            // ✅ Sync bottom nav UI with visible fragment
            if (currentFragment instanceof RecentsFragment) {
                updateFloatingNavSelection(0, false);
            } else if (currentFragment instanceof LibraryFragment) {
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
                        Fragment target = tabIndex == 1 ? libraryFragment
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
            if (selectionBottomSheetView != null) {
                int baseBottomPad = Math.round(8 * getResources().getDisplayMetrics().density);
                selectionBottomSheetView.setPadding(0, 0, 0, systemBars.bottom + baseBottomPad);
            }
            if (selectionSheetController != null) {
                selectionSheetController.setBottomSystemBarInset(systemBars.bottom);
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
            String tag = targetFragment == libraryFragment ? "LIBRARY"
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
        updateBackCallback();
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
        if (searchOverlayController != null) {
            searchOverlayController.release();
        }
    }

    private void setupSearchOverlay() {
        searchOverlayController = new SearchOverlayController(this, floatingSearchButton);
        searchOverlayController.setOnStateChangedListener(this::updateBackCallback);
    }

    private void setupBackHandling() {
        backCallback = new OnBackPressedCallback(false) {
            @Override
            public void handleOnBackPressed() {
                if (searchOverlayController != null && searchOverlayController.isOpen()) {
                    searchOverlayController.hide();
                    return;
                }
                if (selectionSheetController != null && selectionSheetController.handleBack()) {
                    return;
                }
                if (currentFragment != null && !(currentFragment instanceof RecentsFragment)) {
                    switchFragment(recentsFragment);
                    updateFloatingNavSelection(0, true);
                    return;
                }
                updateBackCallback();
            }
        };
        getOnBackPressedDispatcher().addCallback(this, backCallback);
        updateBackCallback();
    }

    private void updateBackCallback() {
        if (backCallback == null) return;
        boolean searchOpen = searchOverlayController != null && searchOverlayController.isOpen();
        boolean selectionActive = selectionSheetController != null && selectionSheetController.isActive();
        boolean notOnRecents = currentFragment != null && !(currentFragment instanceof RecentsFragment);
        backCallback.setEnabled(searchOpen || selectionActive || notOnRecents);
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
                if (libraryFragment instanceof LibraryFragment && libraryFragment.isAdded()) {
                    ((LibraryFragment) libraryFragment).reloadLibrary();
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
        selectionSheetController = new SelectionSheetController(this, new SelectionSheetController.Host() {
            @Override
            public void onSelectionStarted(float offsetPx, @NonNull PathInterpolator enterInterp) {
                updateBackCallback();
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
            }

            @Override
            public void onSelectionFinished(float offsetPx, @NonNull PathInterpolator exitInterp) {
                updateBackCallback();
                PathInterpolator enterInterp = new PathInterpolator(0.2f, 0f, 0f, 1f);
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
                            .setInterpolator(enterInterp)
                            .start();
                }
                if (topFloatingPillsRow != null) {
                    float targetY = getExpandedBarContentHeight();
                    topFloatingPillsRow.animate().cancel();
                    topFloatingPillsRow.animate()
                            .translationY(targetY)
                            .setDuration(180)
                            .setInterpolator(enterInterp)
                            .start();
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
                            .setInterpolator(enterInterp)
                            .start();
                }
            }
        });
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
        return selectionSheetController != null && selectionSheetController.isActive();
    }

    public void startSelectionMode(@NonNull String title, @NonNull SelectionToolbarCallbacks callbacks) {
        if (selectionSheetController != null) {
            selectionSheetController.start(title, callbacks);
        }
    }

    public void updateSelectionTitle(@NonNull String title) {
        if (selectionSheetController != null) {
            selectionSheetController.updateTitle(title);
        }
    }

    public void finishSelectionMode() {
        if (selectionSheetController != null) {
            selectionSheetController.finish();
        }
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
























