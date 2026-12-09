package com.miqu.android.reader.home.activity;

import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.WindowManager;
import android.widget.RadioGroup;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.SearchView;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.viewpager2.widget.ViewPager2;

import com.miqu.android.reader.R;
import com.miqu.android.reader.about.AboutActivity;
import com.miqu.android.reader.home.interfaces.FilesFragmentController;
import com.miqu.android.reader.home.interfaces.HistoryFragmentController;
import com.miqu.android.reader.home.adapters.HomePagerAdapter;
import com.miqu.android.reader.home.interfaces.SearchableFragment;
import com.miqu.android.reader.settings.SettingsActivity;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.tabs.TabLayout;
import com.google.android.material.tabs.TabLayoutMediator;


public class HomeActivity extends AppCompatActivity {
    private ViewPager2 viewPager;
    private MaterialToolbar toolbar;
    private HomePagerAdapter adapter;
    private MenuItem searchItem,actionSort,actionClearHistory;
    private int sorting =2;

    private final String[] titles = {"History", "All Pdfs"};
    private int[] tabIcons = {
            R.drawable.ic_history,
            R.drawable.ic_pdf
    };
    private TabLayout tabLayout;
    private static final String KEY_SORTING = "sorting";
    private static final String KEY_TAB_POSITION = "tab_position";
    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(KEY_SORTING, sorting);
        outState.putInt(KEY_TAB_POSITION, viewPager.getCurrentItem());
    }
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_home);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });

//        getWindow().addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);

        findViews();
        adapter = new HomePagerAdapter(this);
        viewPager.setAdapter(adapter);
        if (savedInstanceState != null) {
            sorting = savedInstanceState.getInt(KEY_SORTING, 2);
            int tabPosition = savedInstanceState.getInt(KEY_TAB_POSITION, 0);
            viewPager.setCurrentItem(tabPosition, false);
        }

        new TabLayoutMediator(tabLayout, viewPager, (tab, position) -> {
            tab.setText(titles[position]); // Set the title
            tab.setIcon(tabIcons[position]);  // Set the icon
        }).attach();


        viewPager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageSelected(int position) {
                super.onPageSelected(position);

                if (position >= 0 && position < titles.length) {
                    toolbar.setSubtitle(titles[position]);
                }

                // Hide/show search based on fragment type
                Fragment fragment = adapter.getFragment(position);
                if (searchItem != null) {
                    searchItem.setVisible(fragment instanceof SearchableFragment);
                }

               if(actionSort != null){
                   actionSort.setVisible(fragment instanceof FilesFragmentController);
               }

               if(actionClearHistory != null){
                   actionClearHistory.setVisible(fragment instanceof HistoryFragmentController);
               }






            }
        });



        OnBackPressedCallback callback = new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if(viewPager.getCurrentItem() > 0){
                    viewPager.setCurrentItem(0);
                } else {
                    finish();
                }
            }
        };

        getOnBackPressedDispatcher().addCallback(this, callback);


    }
    private void findViews() {
        viewPager = findViewById(R.id.viewPager);
        toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        tabLayout = findViewById(R.id.tab_layout);


    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.main_menu, menu);
        searchItem = menu.findItem(R.id.action_search); // Assign it here
        actionSort = menu.findItem(R.id.action_sort);

        actionClearHistory = menu.findItem(R.id.action_clear_history);

        SearchView searchView = (SearchView) searchItem.getActionView();
        if (searchView != null) {
            searchView.setOnQueryTextListener(new SearchView.OnQueryTextListener() {
                @Override
                public boolean onQueryTextSubmit(String query) {
                    sendQueryToFragment(query);
                    return false;
                }

                @Override
                public boolean onQueryTextChange(String newText) {
                    sendQueryToFragment(newText);
                    return false;
                }
            });

            searchView.setQueryHint("Find in document");

            searchItem.setOnActionExpandListener(new MenuItem.OnActionExpandListener() {
                @Override
                public boolean onMenuItemActionExpand(MenuItem item) {
                    for (int i = 0; i < menu.size(); i++) {
                        MenuItem menuItem = menu.getItem(i);
                        if (menuItem.getItemId() != R.id.action_search) {
                            menuItem.setVisible(false);
                        }
                    }
                    return true;
                }

                @Override
                public boolean onMenuItemActionCollapse(MenuItem item) {
                    supportInvalidateOptionsMenu();
                    return true;
                }
            });
        }

        // Initial show/hide when menu is first created
        Fragment currentFragment = adapter.getFragment(viewPager.getCurrentItem());
        searchItem.setVisible(currentFragment instanceof SearchableFragment);
        actionSort.setVisible(currentFragment instanceof FilesFragmentController);
        actionClearHistory.setVisible(currentFragment instanceof HistoryFragmentController);

        return true;
    }


    private void sendQueryToFragment(String query) {
        int position = viewPager.getCurrentItem();
        Fragment fragment = adapter.getFragment(position);

        if (fragment instanceof SearchableFragment) {
            ((SearchableFragment) fragment).onQueryChange(query);
        }
    }



    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
       if (item.getItemId() == R.id.action_settings) {
            startActivity(new Intent(this, SettingsActivity.class));
            return true;
        } else if (item.getItemId() == R.id.action_about) {
            startActivity(new Intent(this, AboutActivity.class));
            return true;
        } else if (item.getItemId() == R.id.action_licenses) {

           return true;
       }
        Fragment currentFragment = adapter.getFragment(viewPager.getCurrentItem());
        if (currentFragment instanceof FilesFragmentController) {
            FilesFragmentController controller = (FilesFragmentController) currentFragment;
            if (item.getItemId() == R.id.action_sort) {
                showSortDialog(controller); // ✅ Pass controller to dialog
                return true;
            }
        }
        if(currentFragment instanceof  HistoryFragmentController){
            HistoryFragmentController controller = (HistoryFragmentController) currentFragment;
            if(item.getItemId() == R.id.action_clear_history){
               showClearHistoryConfirmationDialog(controller);
                return  true;
            }
        }

        return super.onOptionsItemSelected(item);
    }


    private void showClearHistoryConfirmationDialog(HistoryFragmentController controller) {
        new MaterialAlertDialogBuilder(this)
                .setTitle("Clear history")
                .setMessage("Are you sure you want to clear the history?")
                .setPositiveButton("Clear", (dialog, which) -> {
                    controller.onClearAllRequested();
                })
                .setNegativeButton("Cancel", (dialog, which) -> dialog.dismiss())
                .show();
    }


    private void showSortDialog(FilesFragmentController controller) {

        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this);

        View view = LayoutInflater.from(this).inflate(R.layout.dialog_sort_by, null);

        RadioGroup radioGroup = view.findViewById(R.id.radioGroup);
        MaterialButton btnApply = view.findViewById(R.id.btnApply);

        // Pre-select the current sorting option
        switch (sorting) {
            case 0: radioGroup.check(R.id.rbAZ); break;
            case 1: radioGroup.check(R.id.rbZA); break;
            case 2: radioGroup.check(R.id.rbLatestOldest); break;
            case 3: radioGroup.check(R.id.rbOldestLatest); break;
            case 4: radioGroup.check(R.id.rbLargestSmallest); break;
            case 5: radioGroup.check(R.id.rbSmallestLargest); break;
        }

        builder.setView(view);

        AlertDialog dialog = builder.create();

        btnApply.setOnClickListener(v -> {
            int selectedId = radioGroup.getCheckedRadioButtonId();
            int newSorting = sorting;

            if (selectedId == R.id.rbAZ) newSorting = 0;
            else if (selectedId == R.id.rbZA) newSorting = 1;
            else if (selectedId == R.id.rbLatestOldest) newSorting = 2;
            else if (selectedId == R.id.rbOldestLatest) newSorting = 3;
            else if (selectedId == R.id.rbLargestSmallest) newSorting = 4;
            else if (selectedId == R.id.rbSmallestLargest) newSorting = 5;

            if (newSorting != sorting) {
                sorting = newSorting;
                controller.onSortRequested(sorting);
            }

            dialog.dismiss();
        });

        dialog.show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (adapter != null && searchItem != null && actionSort != null) {
            Fragment currentFragment = adapter.getFragment(viewPager.getCurrentItem());
            searchItem.setVisible(currentFragment instanceof SearchableFragment);
            actionSort.setVisible(currentFragment instanceof FilesFragmentController);
        }
    }


}