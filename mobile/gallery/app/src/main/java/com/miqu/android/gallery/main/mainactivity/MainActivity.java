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
import com.miqu.android.gallery.main.all.AllFragment;
import com.miqu.android.gallery.main.foldersfragment.FoldersFragment;
import com.miqu.android.gallery.main.create.CreateFragment;
import com.miqu.android.gallery.main.search.SearchFragment;
import com.miqu.android.gallery.searchactivity.SearchActivity;
import com.miqu.android.gallery.settings.SettingsActivity;

import com.miqu.android.gallery.utils.SharedMediaPool;
import com.google.android.material.appbar.AppBarLayout;
import com.google.android.material.bottomnavigation.BottomNavigationView;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class MainActivity extends AppCompatActivity {
    private Fragment allFragment = new AllFragment();
    private Fragment foldersFragment = new FoldersFragment();
    private Fragment createFragment = new CreateFragment();
    private Fragment searchFragment = new SearchFragment();
    private DrawerLayout drawerLayout;

    private boolean isFragmentsAdded = false;


    private FrameLayout fragmentContainer;
    private static final int REQUEST_PERMISSION = 100;

    private AppBarLayout appBarLayout;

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



        setSupportActionBar(findViewById(R.id.toolbar));



        setupDrawer();
        setupBackHandling();
        checkPermission();

        // 🔥 SHARED ELEMENT HANDLING
//        setExitSharedElementCallback(new SharedElementCallback() {
//            @Override
//            public void onMapSharedElements(List<String> names, Map<String, View> sharedElements) {
//
//                if (!(currentFragment instanceof AllFragment)) {
//                    sharedElements.clear();
//                    return;
//                }
//
//                AllFragment fragment = (AllFragment) currentFragment;
//
//                int position = fragment.getCurrentPosition();
//                View sharedView = fragment.getSharedView();
//
//                if (position == -1 || sharedView == null) {
//                    sharedElements.clear();
//                    return;
//                }
//
//                names.clear();
//                sharedElements.clear();
//
//                String transitionName = "media_" + position;
//                names.add(transitionName);
//                sharedElements.put(transitionName, sharedView);
//            }
//        });
        setUserName();
    }

    private void setUserName() {
        TextView userName = findViewById(R.id.user_name);
        userName.setText(PreferenceManager.getDefaultSharedPreferences(this).getString("user_name", "Tony Stark"));
    }

    private void setupBottomNav(Bundle savedInstanceState) {

        if (savedInstanceState == null) {
            // ✅ First, add all fragments to the container (but don't show any yet)
            androidx.fragment.app.FragmentTransaction transaction =
                    getSupportFragmentManager().beginTransaction();

            transaction.add(R.id.fragment_container, allFragment, "ALL");
            transaction.add(R.id.fragment_container, foldersFragment, "FOLDERS");
            transaction.add(R.id.fragment_container, createFragment, "CREATE");
            transaction.add(R.id.fragment_container, searchFragment, "SEARCH");

            // ✅ Check preference to determine which fragment to show first
            boolean openFoldersOnStart =
                    PreferenceManager.getDefaultSharedPreferences(this)
                            .getBoolean("pref_folders_on_start", false);

            if (openFoldersOnStart) {
                // Show folders fragment, hide others
                transaction.show(foldersFragment);
                transaction.hide(allFragment);
                transaction.hide(createFragment);
                transaction.hide(searchFragment);
                currentFragment = foldersFragment;
            } else {
                // Show all fragment, hide others
                transaction.show(allFragment);
                transaction.hide(foldersFragment);
                transaction.hide(createFragment);
                transaction.hide(searchFragment);
                currentFragment = allFragment;
            }

            transaction.commit();

            // ✅ Now set the bottom navigation selection
            if (openFoldersOnStart) {
                bottomNav.setSelectedItemId(R.id.nav_folders);
            } else {
                bottomNav.setSelectedItemId(R.id.nav_all);
            }

            isFragmentsAdded = true;

        } else {
            // ✅ SAFE restore from saved state
            Fragment f1 = getSupportFragmentManager().findFragmentByTag("ALL");
            Fragment f2 = getSupportFragmentManager().findFragmentByTag("FOLDERS");
            Fragment f3 = getSupportFragmentManager().findFragmentByTag("CREATE");
            Fragment f4 = getSupportFragmentManager().findFragmentByTag("SEARCH");

            if (f1 != null) allFragment = f1;
            if (f2 != null) foldersFragment = f2;
            if (f3 != null) createFragment = f3;
            if (f4 != null) searchFragment = f4;

            // Find currently visible fragment
            currentFragment = getVisibleFragment();

            // ✅ Sync bottom nav UI with visible fragment
            if (currentFragment instanceof AllFragment) {
                bottomNav.setSelectedItemId(R.id.nav_all);
            } else if (currentFragment instanceof FoldersFragment) {
                bottomNav.setSelectedItemId(R.id.nav_folders);
            } else if (currentFragment instanceof CreateFragment) {
                bottomNav.setSelectedItemId(R.id.nav_create);
            }else if (currentFragment instanceof SearchFragment) {
                bottomNav.setSelectedItemId(R.id.nav_search);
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
            } else if (id == R.id.nav_create) {
                switchFragment(createFragment);
                return true;
            }else if (id == R.id.nav_search) {
                switchFragment(searchFragment);
                return true;
            }

            return false;
        });
        // Add this right after bottomNav.setOnItemSelectedListener(...) { ... }

        bottomNav.setOnItemReselectedListener(item -> {
            int id = item.getItemId();

            // If the user taps the search icon while already on the search fragment
            if (id == R.id.nav_search) {
                Intent intent = new Intent(MainActivity.this, SearchActivity.class);
                startActivity(intent);
            }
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

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(0, systemBars.top, 0,0);
            return insets;
        });
//         If need tranparent status abr and item goes through it then just comment the above comment out the follwoing.
//        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.toolbar), (v, insets) -> {
//            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
//            v.setPadding(0, systemBars.top, 0,0);
//            return insets;
//        });



        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.bottom_nav), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(0, 0, 0,systemBars.bottom);
            return insets;
        });

    }


    private void switchFragment(Fragment targetFragment) {
        if (currentFragment == targetFragment) return;
        if (targetFragment == null) return;

        androidx.fragment.app.FragmentTransaction transaction =
                getSupportFragmentManager().beginTransaction();

        // ✅ If fragments haven't been added yet, add them first
        if (!isFragmentsAdded) {
            transaction.add(R.id.fragment_container, allFragment, "ALL");
            transaction.add(R.id.fragment_container, foldersFragment, "FOLDERS");
            transaction.add(R.id.fragment_container, createFragment, "CREATE");
            transaction.add(R.id.fragment_container, searchFragment, "SEARCH");
            transaction.hide(allFragment);
            transaction.hide(foldersFragment);
            transaction.hide(createFragment);
            transaction.hide(searchFragment);
            isFragmentsAdded = true;
        }

        // ✅ Hide current fragment if exists
        if (currentFragment != null) {
            transaction.hide(currentFragment);
        }

        // ✅ Show target fragment
        transaction.show(targetFragment);
        transaction.commit();

        currentFragment = targetFragment;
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
        } else if (id == R.id.action_add_new) {
            bottomNav.setSelectedItemId(R.id.nav_create);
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
            } else if (allFragment instanceof AllFragment) {
                ((AllFragment) allFragment).reloadMedia();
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
}
























