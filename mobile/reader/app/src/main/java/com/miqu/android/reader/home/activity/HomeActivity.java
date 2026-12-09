package com.miqu.android.reader.home.activity;

import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.RadioGroup;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;
import androidx.core.graphics.ColorUtils;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.search.SearchBar;
import com.google.android.material.search.SearchView;
import com.google.android.material.tabs.TabLayout;
import com.google.android.material.tabs.TabLayoutMediator;
import com.miqu.android.reader.R;
import com.miqu.android.reader.about.AboutActivity;
import com.miqu.android.reader.home.adapters.HomePagerAdapter;
import com.miqu.android.reader.home.adapters.PdfSearchAdapter;
import com.miqu.android.reader.home.adapters.PdfSearchAdapter.SearchHit;
import com.miqu.android.reader.home.dataclass.HistoryItem;
import com.miqu.android.reader.home.interfaces.FilesFragmentController;
import com.miqu.android.reader.home.interfaces.HistoryFragmentController;
import com.miqu.android.reader.home.utils.HistoryManager;
import com.miqu.android.reader.home.utils.PdfIndexDatabaseHelper;
import com.miqu.android.reader.pdfreader.activity.PdfReaderActivity;
import com.miqu.android.reader.settings.SettingsActivity;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class HomeActivity extends AppCompatActivity {

    private ViewPager2 viewPager;
    private SearchBar searchBar;
    private SearchView searchView;
    private TabLayout tabLayout;
    private HomePagerAdapter adapter;
    private PdfSearchAdapter searchAdapter;
    private TextView textNoResults;
    private MenuItem actionSort, actionClearHistory;
    private int sorting = 2;

    private final Handler searchHandler = new Handler(Looper.getMainLooper());
    private Runnable searchRunnable;

    private final String[] titles = {"History", "All Pdfs"};
    private final int[] tabIcons = {
            R.drawable.ic_history,
            R.drawable.ic_pdf
    };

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
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_home);

        findViews();
        setupInsets();
        setupSearch();

        adapter = new HomePagerAdapter(this);
        viewPager.setAdapter(adapter);
        if (savedInstanceState != null) {
            sorting = savedInstanceState.getInt(KEY_SORTING, 2);
            int tabPosition = savedInstanceState.getInt(KEY_TAB_POSITION, 0);
            viewPager.setCurrentItem(tabPosition, false);
        }

        new TabLayoutMediator(tabLayout, viewPager, (tab, position) -> {
            tab.setText(titles[position]);
            tab.setIcon(tabIcons[position]);
        }).attach();

        viewPager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageSelected(int position) {
                super.onPageSelected(position);
                updateMenuForTab(position);
            }
        });

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (searchView.isShowing()) {
                    searchView.hide();
                } else if (viewPager.getCurrentItem() > 0) {
                    viewPager.setCurrentItem(0);
                } else {
                    finish();
                }
            }
        });
    }

    private void findViews() {
        viewPager = findViewById(R.id.viewPager);
        searchBar = findViewById(R.id.search_bar);
        setSupportActionBar(searchBar);
        searchView = findViewById(R.id.search_view);
        tabLayout = findViewById(R.id.tab_layout);
        textNoResults = findViewById(R.id.text_no_results);
    }

    private void setupInsets() {
        final int baseSearchMargin = Math.round(8 * getResources().getDisplayMetrics().density);
        final int scrimFadePx = Math.round(14 * getResources().getDisplayMetrics().density);

        View statusBarScrim = findViewById(R.id.status_bar_scrim);
        if (statusBarScrim != null) {
            int surfaceColor = MaterialColors.getColor(
                    statusBarScrim, com.google.android.material.R.attr.colorSurface, Color.BLACK);
            int topAlpha = ColorUtils.setAlphaComponent(surfaceColor, 220);
            int midAlpha = ColorUtils.setAlphaComponent(surfaceColor, 140);
            statusBarScrim.setBackground(new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{topAlpha, midAlpha, Color.TRANSPARENT}
            ));
        }

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, 0, systemBars.right, 0);

            if (statusBarScrim != null) {
                ViewGroup.LayoutParams scrimLp = statusBarScrim.getLayoutParams();
                scrimLp.height = systemBars.top + scrimFadePx;
                statusBarScrim.setLayoutParams(scrimLp);
            }

            if (searchBar != null && searchBar.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) searchBar.getLayoutParams();
                lp.topMargin = baseSearchMargin + systemBars.top;
                searchBar.setLayoutParams(lp);
            }

            tabLayout.setPadding(0, 0, 0, systemBars.bottom);
            tabLayout.post(() -> viewPager.setPadding(0, 0, 0, tabLayout.getHeight()));
            return insets;
        });
    }

    private void setupSearch() {
        searchView.setupWithSearchBar(searchBar);

        RecyclerView recyclerSearch = findViewById(R.id.recycler_search_results);
        searchAdapter = new PdfSearchAdapter(hit -> hit.onClick.run());
        recyclerSearch.setLayoutManager(new LinearLayoutManager(this));
        recyclerSearch.setAdapter(searchAdapter);

        searchView.getEditText().addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                String q = s != null ? s.toString() : "";
                if (searchRunnable != null) searchHandler.removeCallbacks(searchRunnable);
                searchRunnable = () -> executeSearch(q);
                searchHandler.postDelayed(searchRunnable, 150);
            }
        });

        searchView.addTransitionListener((sv, previousState, newState) -> {
            if (newState == SearchView.TransitionState.SHOWN) {
                executeSearch(searchView.getText().toString());
            }
        });
    }

    private void executeSearch(String rawQuery) {
        String q = rawQuery == null ? "" : rawQuery.trim().toLowerCase(Locale.getDefault());
        new Thread(() -> {
            List<SearchHit> hits = new ArrayList<>();
            Set<String> seenKeys = new HashSet<>();

            java.util.Map<String, File> indexedByName = new java.util.HashMap<>();
            List<File> indexedMatches = new ArrayList<>();
            try (PdfIndexDatabaseHelper helper = new PdfIndexDatabaseHelper(this);
                 SQLiteDatabase db = helper.getReadableDatabase();
                 Cursor cursor = db.query(
                         PdfIndexDatabaseHelper.TABLE_NAME,
                         new String[]{PdfIndexDatabaseHelper.COLUMN_NAME, PdfIndexDatabaseHelper.COLUMN_PATH},
                         q.isEmpty() ? null : "(" + PdfIndexDatabaseHelper.COLUMN_NAME + " LIKE ? OR "
                                 + PdfIndexDatabaseHelper.COLUMN_PATH + " LIKE ?)",
                         q.isEmpty() ? null : new String[]{"%" + q + "%", "%" + q + "%"},
                         null, null, PdfIndexDatabaseHelper.COLUMN_MODIFIED + " DESC", "60")) {
                while (cursor.moveToNext()) {
                    String name = cursor.getString(0);
                    String path = cursor.getString(1);
                    if (name == null || path == null) continue;
                    File file = new File(path);
                    if (!file.exists()) continue;
                    indexedByName.put(name, file);
                    indexedMatches.add(file);
                }
            } catch (Exception ignored) {}

            List<HistoryItem> history = HistoryManager.getHistory(this);
            for (HistoryItem item : history) {
                String name = item.getFileName();
                String uriStr = item.getFileUri();
                if (name == null || uriStr == null) continue;
                File indexedFile = indexedByName.get(name);
                String loc = indexedFile != null ? formatLocation(indexedFile) : null;
                boolean matches = q.isEmpty()
                        || name.toLowerCase(Locale.getDefault()).contains(q)
                        || (loc != null && loc.toLowerCase(Locale.getDefault()).contains(q));
                if (matches) {
                    seenKeys.add(indexedFile != null ? indexedFile.getAbsolutePath() : name);
                    String subtitle = loc != null ? "Recent • " + loc : "Recent";
                    hits.add(new SearchHit(name, subtitle, () -> openPdfUri(Uri.parse(uriStr), name)));
                }
            }

            for (File file : indexedMatches) {
                String absPath = file.getAbsolutePath();
                if (seenKeys.contains(absPath) || seenKeys.contains(file.getName())) continue;
                seenKeys.add(absPath);
                hits.add(new SearchHit(file.getName(), formatLocation(file), () -> openPdfFile(file)));
            }

            runOnUiThread(() -> {
                searchAdapter.submitList(hits);
                textNoResults.setVisibility(hits.isEmpty() ? View.VISIBLE : View.GONE);
            });
        }, "reader-search").start();
    }

    private String formatLocation(@NonNull File file) {
        File parent = file.getParentFile();
        if (parent == null) return "PDF";
        String path = parent.getAbsolutePath();
        String extRoot = android.os.Environment.getExternalStorageDirectory().getAbsolutePath();
        if (path.equals(extRoot)) return "Internal Storage";
        if (path.startsWith(extRoot + "/")) {
            return path.substring(extRoot.length() + 1);
        }
        return path;
    }

    private void openPdfFile(@NonNull File file) {
        Uri uri = FileProvider.getUriForFile(this, "com.miqu.android.reader.fileprovider", file);
        openPdfUri(uri, file.getName());
    }

    private void openPdfUri(@NonNull Uri uri, @NonNull String fileName) {
        Intent intent = new Intent(this, PdfReaderActivity.class);
        intent.putExtra("file_uri", uri);
        intent.putExtra("file_name", fileName);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(intent);
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.main_menu, menu);
        actionSort = menu.findItem(R.id.action_sort);
        actionClearHistory = menu.findItem(R.id.action_clear_history);
        updateMenuForTab(viewPager.getCurrentItem());
        return true;
    }

    private void updateMenuForTab(int position) {
        if (adapter == null) return;
        Fragment fragment = adapter.getFragment(position);
        if (actionSort != null) {
            actionSort.setVisible(fragment instanceof FilesFragmentController);
        }
        if (actionClearHistory != null) {
            actionClearHistory.setVisible(fragment instanceof HistoryFragmentController);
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
                showSortDialog(controller);
                return true;
            }
        }
        if (currentFragment instanceof HistoryFragmentController) {
            HistoryFragmentController controller = (HistoryFragmentController) currentFragment;
            if (item.getItemId() == R.id.action_clear_history) {
                showClearHistoryConfirmationDialog(controller);
                return true;
            }
        }
        return super.onOptionsItemSelected(item);
    }

    private void showClearHistoryConfirmationDialog(HistoryFragmentController controller) {
        new MaterialAlertDialogBuilder(this)
                .setTitle("Clear history")
                .setMessage("Are you sure you want to clear the history?")
                .setPositiveButton("Clear", (dialog, which) -> controller.onClearAllRequested())
                .setNegativeButton("Cancel", (dialog, which) -> dialog.dismiss())
                .show();
    }

    private void showSortDialog(FilesFragmentController controller) {
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this);
        View view = LayoutInflater.from(this).inflate(R.layout.dialog_sort_by, null);

        RadioGroup radioGroup = view.findViewById(R.id.radioGroup);
        MaterialButton btnApply = view.findViewById(R.id.btnApply);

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
        if (viewPager != null) {
            updateMenuForTab(viewPager.getCurrentItem());
        }
    }
}
