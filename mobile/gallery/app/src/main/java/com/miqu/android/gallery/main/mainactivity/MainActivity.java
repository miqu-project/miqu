package com.miqu.android.gallery.main.mainactivity;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Bundle;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.FrameLayout;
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

import com.miqu.android.gallery.R;
import com.miqu.android.gallery.about.AboutActivity;
import com.miqu.android.gallery.storage.StorageManagerActivity;
import com.miqu.android.gallery.main.all.AllFragment;
import com.miqu.android.gallery.main.foldersfragment.FoldersFragment;
import com.miqu.android.gallery.searchactivity.SearchActivity;
import com.miqu.android.gallery.settings.SettingsActivity;

import com.miqu.android.gallery.utils.SharedMediaPool;
import com.google.android.material.appbar.AppBarLayout;
import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.search.SearchBar;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class MainActivity extends AppCompatActivity {
    private Fragment allFragment = new AllFragment();
    private Fragment foldersFragment = new FoldersFragment();
    private DrawerLayout drawerLayout;

    private boolean isFragmentsAdded = false;


    private FrameLayout fragmentContainer;
    private static final int REQUEST_PERMISSION = 100;

    private AppBarLayout appBarLayout;
    private SearchBar searchBar;
    private MaterialToolbar selectionToolbar;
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
    private BottomNavigationView bottomNav;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_main);


        setupInsets();

        drawerLayout = findViewById(R.id.drawerLayout);
        appBarLayout = findViewById(R.id.app_bar);

        bottomNav = findViewById(R.id.bottom_nav);
        setupBottomNav(savedInstanceState);

        fragmentContainer = findViewById(R.id.fragment_container);

        searchBar = findViewById(R.id.search_bar);
        selectionToolbar = findViewById(R.id.selection_toolbar);
        selectionToolbar.setNavigationOnClickListener(v -> finishSelectionMode());
        setSupportActionBar(searchBar);
        searchBar.setOnClickListener(v ->
                startActivity(new Intent(MainActivity.this, SearchActivity.class))
        );



        setupDrawer();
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
                transaction.add(R.id.fragment_container, allFragment, "ALL");
                currentFragment = allFragment;
            }

            transaction.commit();

            bottomNav.setSelectedItemId(openFoldersOnStart ? R.id.nav_folders : R.id.nav_all);
            isFragmentsAdded = true;

        } else {
            // ✅ SAFE restore from saved state
            Fragment f1 = getSupportFragmentManager().findFragmentByTag("ALL");
            Fragment f2 = getSupportFragmentManager().findFragmentByTag("FOLDERS");

            if (f1 != null) allFragment = f1;
            if (f2 != null) foldersFragment = f2;

            // Find currently visible fragment
            currentFragment = getVisibleFragment();

            // ✅ Sync bottom nav UI with visible fragment
            if (currentFragment instanceof AllFragment) {
                bottomNav.setSelectedItemId(R.id.nav_all);
            } else if (currentFragment instanceof FoldersFragment) {
                bottomNav.setSelectedItemId(R.id.nav_folders);
            }

            isFragmentsAdded = true;
        }

        bottomNav.setOnItemSelectedListener(item -> {
            int id = item.getItemId();

            if (id == R.id.nav_all) {
                switchFragment(allFragment);
                return true;
            } else if (id == R.id.nav_folders) {
                switchFragment(foldersFragment);
                return true;
            }

            return false;
        });
    }
    // 🔥 return transition handler
    @Override
    public void onActivityReenter(int resultCode, Intent data) {
        super.onActivityReenter(resultCode, data);
        if (data == null) return;

        // This is the mediaIndex (photo index) returned by ViewerActivity
        int position = data.getIntExtra("RETURN_POSITION", -1);
        if (position == -1) return;

        if (currentFragment instanceof AllFragment) {
            // AllFragment will now internally translate this into the adapter position
            ((AllFragment) currentFragment).handleReenter(position);
        }
    }

    // ------------------------
    // UI SETUP
    // ------------------------

    private void setupInsets() {

        final int baseSearchMargin = Math.round(8 * getResources().getDisplayMetrics().density);
        final int scrimFadePx = Math.round(14 * getResources().getDisplayMetrics().density);
        View searchBarView = findViewById(R.id.search_bar);
        View selectionToolbarView = findViewById(R.id.selection_toolbar);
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
            v.setPadding(systemBars.left, 0, systemBars.right, 0);
            if (statusBarScrim != null) {
                android.view.ViewGroup.LayoutParams scrimLp = statusBarScrim.getLayoutParams();
                scrimLp.height = systemBars.top + scrimFadePx;
                statusBarScrim.setLayoutParams(scrimLp);
            }
            if (searchBarView != null && searchBarView.getLayoutParams() instanceof android.view.ViewGroup.MarginLayoutParams) {
                android.view.ViewGroup.MarginLayoutParams lp =
                        (android.view.ViewGroup.MarginLayoutParams) searchBarView.getLayoutParams();
                lp.topMargin = baseSearchMargin + systemBars.top;
                searchBarView.setLayoutParams(lp);
            }
            if (selectionToolbarView != null) {
                selectionToolbarView.setPadding(0, systemBars.top, 0, 0);
            }
            return insets;
        });



        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.bottom_nav), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(0, 0, 0,systemBars.bottom);
            return insets;
        });

    }


    private void switchFragment(Fragment targetFragment) {
        if (currentFragment == targetFragment) return;
        if (targetFragment == null) return;
        if (isSelectionModeActive()) finishSelectionMode();

        androidx.fragment.app.FragmentTransaction transaction =
                getSupportFragmentManager().beginTransaction();

        if (currentFragment != null) {
            transaction.hide(currentFragment);
        }

        if (!targetFragment.isAdded()) {
            String tag = targetFragment == foldersFragment ? "FOLDERS" : "ALL";
            transaction.add(R.id.fragment_container, targetFragment, tag);
        } else {
            transaction.show(targetFragment);
        }
        transaction.commit();

        currentFragment = targetFragment;
        isFragmentsAdded = true;
    }
    private Fragment getVisibleFragment() {
        for (Fragment fragment : getSupportFragmentManager().getFragments()) {
            if (fragment != null && fragment.isVisible()) {
                return fragment;
            }
        }
        return null;
    }


    private void setupDrawer() {

        findViewById(R.id.close_sheet).setOnClickListener(v ->
                drawerLayout.closeDrawer(GravityCompat.END)
        );

        findViewById(R.id.settings).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                startActivity(new Intent(MainActivity.this, SettingsActivity.class));
            }
        });

        findViewById(R.id.about).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                startActivity(new Intent(MainActivity.this, AboutActivity.class));
            }
        });

        findViewById(R.id.clean_up).setOnClickListener(v ->
                startActivity(new Intent(MainActivity.this, StorageManagerActivity.class))
        );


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

    }


    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.menu_main_activity_toolbar, menu);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {

        int id = item.getItemId();
        if (id == R.id.action_main_options_menu) {
            drawerLayout.openDrawer(GravityCompat.END);
            return true;
        }
        return super.onOptionsItemSelected(item);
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
        if (isSelectionModeActive()) {
            finishSelectionMode();
            return;
        }
        if (drawerLayout.isDrawerOpen(GravityCompat.END)) {
            drawerLayout.closeDrawer(GravityCompat.END);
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
                if (allFragment instanceof AllFragment && allFragment.isAdded()) {
                    ((AllFragment) allFragment).reloadMedia();
                }
                if (foldersFragment instanceof FoldersFragment && foldersFragment.isAdded()) {
                    ((FoldersFragment) foldersFragment).reloadAlbums();
                }
            }
            // Fragments will refresh when they become visible
        }
    }
    @Override
    protected void onPostResume() {
        super.onPostResume();
        bottomNav.post(() -> {
            int height = bottomNav.getHeight();
            fragmentContainer.setPadding(0, 0, 0, height);
        });
    }
    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // Update padding immediately on orientation change
        bottomNav.post(() -> {
            int bottomNavHeight = bottomNav.getHeight();
            fragmentContainer.setPadding(0, 0, 0, bottomNavHeight);
        });
    }
    public void hideAppBar(){
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                appBarLayout.setExpanded(false);
            }
        });

    }

    public boolean isSelectionModeActive() {
        return selectionCallbacks != null;
    }

    public void startSelectionMode(@NonNull String title, @NonNull SelectionToolbarCallbacks callbacks) {
        selectionCallbacks = callbacks;
        searchBar.setVisibility(View.GONE);
        if (statusBarScrim != null) statusBarScrim.setVisibility(View.GONE);

        selectionToolbar.setTitle(title);
        selectionToolbar.getMenu().clear();
        selectionToolbar.inflateMenu(R.menu.menu_gallery_activity_action_mode);
        callbacks.onConfigureMenu(selectionToolbar.getMenu());
        selectionToolbar.setOnMenuItemClickListener(callbacks::onMenuItemClicked);
        selectionToolbar.setVisibility(View.VISIBLE);

        int surfaceColor = MaterialColors.getColor(
                selectionToolbar,
                com.google.android.material.R.attr.colorSurfaceContainer,
                android.graphics.Color.TRANSPARENT
        );
        appBarLayout.setBackgroundColor(surfaceColor);
        appBarLayout.setExpanded(true, false);
        drawerLayout.setDrawerLockMode(DrawerLayout.LOCK_MODE_LOCKED_CLOSED, GravityCompat.END);
    }

    public void updateSelectionTitle(@NonNull String title) {
        if (selectionToolbar != null) {
            selectionToolbar.setTitle(title);
        }
    }

    public void finishSelectionMode() {
        if (selectionCallbacks == null) return;
        SelectionToolbarCallbacks cb = selectionCallbacks;
        selectionCallbacks = null;

        selectionToolbar.setVisibility(View.GONE);
        searchBar.setVisibility(View.VISIBLE);
        if (statusBarScrim != null) statusBarScrim.setVisibility(View.VISIBLE);
        appBarLayout.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        drawerLayout.setDrawerLockMode(DrawerLayout.LOCK_MODE_UNLOCKED, GravityCompat.END);
        cb.onSelectionClosed();
    }
}
























