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
import androidx.core.view.GravityCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentTransaction;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.search.SearchBar;
import com.google.android.material.search.SearchView;
import com.miqu.android.reader.R;
import com.miqu.android.reader.about.AboutActivity;
import com.miqu.android.reader.home.adapters.PdfSearchAdapter;
import com.miqu.android.reader.home.fragments.FilesFragment;
import com.miqu.android.reader.home.fragments.HistoryFragment;
import com.miqu.android.reader.home.fragments.MoreFragment;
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

    private View fragmentContainer;
    private View searchBarContainer;
    private SearchBar searchBar;
    private SearchView searchView;
    private BottomNavigationView bottomNav;
    private HistoryFragment historyFragment;
    private FilesFragment filesFragment;
    private MoreFragment moreFragment;
    private PdfSearchAdapter searchAdapter;
    private TextView textNoResults;
    private View btnSort;
    private int sorting = 2;
    private int currentTabPosition = 0;

    private final Handler searchHandler = new Handler(Looper.getMainLooper());
    private Runnable searchRunnable;

    private static final String KEY_SORTING = "sorting";
    private static final String KEY_TAB_POSITION = "tab_position";
    private static final String TAG_HISTORY = "tab_history";
    private static final String TAG_FILES = "tab_files";
    private static final String TAG_MORE = "tab_more";

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(KEY_SORTING, sorting);
        outState.putInt(KEY_TAB_POSITION, currentTabPosition);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_home);

        findViews();
        setupInsets();
        setupSearch();

        if (savedInstanceState != null) {
            sorting = savedInstanceState.getInt(KEY_SORTING, 2);
            currentTabPosition = savedInstanceState.getInt(KEY_TAB_POSITION, 0);
            historyFragment = (HistoryFragment) getSupportFragmentManager().findFragmentByTag(TAG_HISTORY);
            filesFragment = (FilesFragment) getSupportFragmentManager().findFragmentByTag(TAG_FILES);
            moreFragment = (MoreFragment) getSupportFragmentManager().findFragmentByTag(TAG_MORE);
        }
        if (historyFragment == null) {
            historyFragment = new HistoryFragment();
        }
        if (filesFragment == null) {
            filesFragment = new FilesFragment();
        }
        if (moreFragment == null) {
            moreFragment = new MoreFragment();
        }

        int initialNavId = currentTabPosition == 1 ? R.id.nav_all_pdfs
                : (currentTabPosition == 2 ? R.id.nav_more : R.id.nav_history);
        bottomNav.setSelectedItemId(initialNavId);
        switchToTab(currentTabPosition);

        bottomNav.setOnItemSelectedListener(item -> {
            int id = item.getItemId();
            if (id == R.id.nav_history) {
                switchToTab(0);
                return true;
            } else if (id == R.id.nav_all_pdfs) {
                switchToTab(1);
                return true;
            } else if (id == R.id.nav_more) {
                switchToTab(2);
                return true;
            }
            return false;
        });

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (searchView.isShowing()) {
                    searchView.hide();
                } else if (currentTabPosition > 0) {
                    bottomNav.setSelectedItemId(R.id.nav_history);
                } else {
                    finish();
                }
            }
        });
    }

    private void switchToTab(int position) {
        currentTabPosition = position;
        Fragment target = position == 1 ? filesFragment : (position == 2 ? moreFragment : historyFragment);
        String targetTag = position == 1 ? TAG_FILES : (position == 2 ? TAG_MORE : TAG_HISTORY);

        FragmentTransaction tx = getSupportFragmentManager().beginTransaction();
        if (!target.isAdded()) {
            tx.add(R.id.fragment_container, target, targetTag);
        } else {
            tx.show(target);
        }
        Fragment[] all = {historyFragment, filesFragment, moreFragment};
        for (Fragment f : all) {
            if (f != target && f != null && f.isAdded()) {
                tx.hide(f);
            }
        }
        tx.commit();
        updateMenuForTab(position);
        slideUpBottomNav();
    }

    private void slideUpBottomNav() {
        if (bottomNav == null) return;
        ViewGroup.LayoutParams lp = bottomNav.getLayoutParams();
        if (lp instanceof androidx.coordinatorlayout.widget.CoordinatorLayout.LayoutParams) {
            androidx.coordinatorlayout.widget.CoordinatorLayout.Behavior<?> behavior =
                    ((androidx.coordinatorlayout.widget.CoordinatorLayout.LayoutParams) lp).getBehavior();
            if (behavior instanceof com.google.android.material.behavior.HideBottomViewOnScrollBehavior) {
                @SuppressWarnings("unchecked")
                com.google.android.material.behavior.HideBottomViewOnScrollBehavior<View> hideBehavior =
                        (com.google.android.material.behavior.HideBottomViewOnScrollBehavior<View>) behavior;
                hideBehavior.slideUp(bottomNav);
            }
        }
    }

    private void findViews() {
        fragmentContainer = findViewById(R.id.fragment_container);
        searchBarContainer = findViewById(R.id.search_bar_container);
        searchBar = findViewById(R.id.search_bar);
        btnSort = findViewById(R.id.btn_sort);
        if (btnSort != null) {
            btnSort.setOnClickListener(v -> {
                if (currentTabPosition == 1 && filesFragment != null) {
                    showSortDialog(filesFragment);
                }
            });
        }
        searchView = findViewById(R.id.search_view);
        bottomNav = findViewById(R.id.bottom_nav);
        textNoResults = findViewById(R.id.text_no_results);
    }

    public void requestClearHistory() {
        showClearHistoryConfirmationDialog(findHistoryController());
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

            if (searchBarContainer != null && searchBarContainer.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) searchBarContainer.getLayoutParams();
                lp.topMargin = baseSearchMargin + systemBars.top;
                searchBarContainer.setLayoutParams(lp);
            }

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

    private void updateMenuForTab(int position) {
        if (btnSort != null) {
            btnSort.setVisibility(position == 1 ? View.VISIBLE : View.GONE);
        }
    }

    private HistoryFragmentController findHistoryController() {
        for (Fragment fragment : getSupportFragmentManager().getFragments()) {
            if (fragment instanceof HistoryFragmentController) {
                return (HistoryFragmentController) fragment;
            }
        }
        return null;
    }

    private void showClearHistoryConfirmationDialog(HistoryFragmentController controller) {
        new MaterialAlertDialogBuilder(this)
                .setTitle("Clear history")
                .setMessage("Are you sure you want to clear the history?")
                .setPositiveButton("Clear", (dialog, which) -> {
                    if (controller != null) {
                        controller.onClearAllRequested();
                    } else {
                        HistoryManager.clearHistory(this);
                    }
                })
                .setNegativeButton("Cancel", (dialog, which) -> dialog.dismiss())
                .show();
    }

    private void showSortDialog(FilesFragmentController controller) {
        BottomSheetDialog sortSheet = new BottomSheetDialog(this);
        View view = LayoutInflater.from(this).inflate(R.layout.dialog_sort_by, null);
        sortSheet.setContentView(view);

        RadioGroup radioGroup = view.findViewById(R.id.radioGroup);
        switch (sorting) {
            case 0: radioGroup.check(R.id.rbAZ); break;
            case 1: radioGroup.check(R.id.rbZA); break;
            case 2: radioGroup.check(R.id.rbLatestOldest); break;
            case 3: radioGroup.check(R.id.rbOldestLatest); break;
            case 4: radioGroup.check(R.id.rbLargestSmallest); break;
            case 5: radioGroup.check(R.id.rbSmallestLargest); break;
        }

        int[] optionIds = {
                R.id.rbAZ,
                R.id.rbZA,
                R.id.rbLatestOldest,
                R.id.rbOldestLatest,
                R.id.rbLargestSmallest,
                R.id.rbSmallestLargest
        };
        for (int i = 0; i < optionIds.length; i++) {
            final int optionSort = i;
            View option = view.findViewById(optionIds[i]);
            if (option != null) {
                option.setOnClickListener(v -> {
                    if (optionSort != sorting) {
                        sorting = optionSort;
                        controller.onSortRequested(sorting);
                    }
                    sortSheet.dismiss();
                });
            }
        }

        sortSheet.show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateMenuForTab(currentTabPosition);
    }
}
