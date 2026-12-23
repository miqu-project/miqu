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
import android.view.animation.PathInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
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
import androidx.transition.ChangeBounds;
import androidx.transition.TransitionManager;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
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
    private View searchOverlay;
    private View searchOverlayBackButton;
    private EditText searchOverlayInput;
    private View searchOverlayClearButton;
    private RecyclerView recyclerSearchResults;
    private boolean isSearchOverlayOpen = false;
    private OnBackPressedCallback backCallback;
    private View bottomNavContainer;
    private ViewGroup floatingNavPill;
    private View floatingSearchButton;
    private View[] navTabs;
    private View[] navIcons;
    private TextView[] navLabels;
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

        switchToTab(currentTabPosition);

        if (navTabs != null) {
            for (int i = 0; i < navTabs.length; i++) {
                final int tabIndex = i;
                if (navTabs[i] != null) {
                    navTabs[i].setOnClickListener(v -> {
                        if (currentTabPosition != tabIndex) {
                            switchToTab(tabIndex);
                        }
                    });
                }
            }
        }

        setupBackHandling();
    }

    private void setupBackHandling() {
        backCallback = new OnBackPressedCallback(false) {
            @Override
            public void handleOnBackPressed() {
                if (isSearchOverlayOpen) {
                    hideSearchOverlay();
                    return;
                }
                if (currentTabPosition > 0) {
                    switchToTab(0);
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
        backCallback.setEnabled(isSearchOverlayOpen || currentTabPosition > 0);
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
        updateFloatingNavSelection(position, true);
        slideUpBottomNav();
        updateBackCallback();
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
                this, com.google.android.material.R.attr.colorOnSecondaryContainer, Color.BLACK);
        int inactiveTextColor = MaterialColors.getColor(
                this, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY);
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

    private void slideUpBottomNav() {
        if (bottomNavContainer == null) return;
        ViewGroup.LayoutParams lp = bottomNavContainer.getLayoutParams();
        if (lp instanceof androidx.coordinatorlayout.widget.CoordinatorLayout.LayoutParams) {
            androidx.coordinatorlayout.widget.CoordinatorLayout.Behavior<?> behavior =
                    ((androidx.coordinatorlayout.widget.CoordinatorLayout.LayoutParams) lp).getBehavior();
            if (behavior instanceof com.google.android.material.behavior.HideBottomViewOnScrollBehavior) {
                @SuppressWarnings("unchecked")
                com.google.android.material.behavior.HideBottomViewOnScrollBehavior<View> hideBehavior =
                        (com.google.android.material.behavior.HideBottomViewOnScrollBehavior<View>) behavior;
                hideBehavior.slideUp(bottomNavContainer);
            }
        }
    }

    private void findViews() {
        fragmentContainer = findViewById(R.id.fragment_container);
        searchBarContainer = findViewById(R.id.search_bar_container);
        btnSort = findViewById(R.id.btn_sort);
        if (btnSort != null) {
            btnSort.setOnClickListener(v -> {
                if (currentTabPosition == 1 && filesFragment != null) {
                    showSortDialog(filesFragment);
                }
            });
        }
        searchOverlay = findViewById(R.id.search_overlay);
        searchOverlayBackButton = findViewById(R.id.search_overlay_back_button);
        searchOverlayInput = findViewById(R.id.search_overlay_input);
        searchOverlayClearButton = findViewById(R.id.search_overlay_clear_button);
        recyclerSearchResults = findViewById(R.id.recycler_search_results);
        bottomNavContainer = findViewById(R.id.bottom_nav_container);
        floatingNavPill = findViewById(R.id.floating_nav_pill);
        floatingSearchButton = findViewById(R.id.floating_search_button);
        navTabs = new View[]{
                findViewById(R.id.nav_tab_history),
                findViewById(R.id.nav_tab_files),
                findViewById(R.id.nav_tab_more)
        };
        navIcons = new View[]{
                findViewById(R.id.nav_icon_history),
                findViewById(R.id.nav_icon_files),
                findViewById(R.id.nav_icon_more)
        };
        navLabels = new TextView[]{
                findViewById(R.id.nav_label_history),
                findViewById(R.id.nav_label_files),
                findViewById(R.id.nav_label_more)
        };
        textNoResults = findViewById(R.id.text_no_results);
    }

    public void requestClearHistory() {
        showClearHistoryConfirmationDialog(findHistoryController());
    }

    private void setupInsets() {
        final int baseSearchMargin = Math.round(4 * getResources().getDisplayMetrics().density);
        final int baseBottomNavMargin = Math.round(6 * getResources().getDisplayMetrics().density);
        final int baseListPad = Math.round(8 * getResources().getDisplayMetrics().density);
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
            Insets imeInsets = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime());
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

            if (bottomNavContainer != null && bottomNavContainer.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) bottomNavContainer.getLayoutParams();
                lp.bottomMargin = baseBottomNavMargin + systemBars.bottom;
                bottomNavContainer.setLayoutParams(lp);
            }

            if (searchOverlay != null) {
                searchOverlay.setPadding(0, systemBars.top, 0, 0);
            }

            if (recyclerSearchResults != null) {
                recyclerSearchResults.setPadding(
                        0,
                        baseListPad,
                        0,
                        Math.max(systemBars.bottom, imeInsets.bottom) + baseListPad * 2
                );
            }

            return insets;
        });
    }

    private void setupSearch() {
        searchAdapter = new PdfSearchAdapter(hit -> hit.onClick.run());
        if (recyclerSearchResults != null) {
            recyclerSearchResults.setLayoutManager(new LinearLayoutManager(this));
            recyclerSearchResults.setAdapter(searchAdapter);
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
                public void onTextChanged(CharSequence s, int start, int before, int count) {}

                @Override
                public void afterTextChanged(Editable s) {
                    String q = s != null ? s.toString() : "";
                    if (searchOverlayClearButton != null) {
                        searchOverlayClearButton.setVisibility(q.isEmpty() ? View.GONE : View.VISIBLE);
                    }
                    if (searchRunnable != null) searchHandler.removeCallbacks(searchRunnable);
                    searchRunnable = () -> executeSearch(q);
                    searchHandler.postDelayed(searchRunnable, 150);
                }
            });
            searchOverlayInput.setOnEditorActionListener((v, actionId, event) -> {
                if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                    String q = searchOverlayInput.getText() != null
                            ? searchOverlayInput.getText().toString()
                            : "";
                    if (searchRunnable != null) searchHandler.removeCallbacks(searchRunnable);
                    executeSearch(q);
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
        updateBackCallback();
        String currentText = searchOverlayInput != null && searchOverlayInput.getText() != null
                ? searchOverlayInput.getText().toString()
                : "";
        if (searchOverlayClearButton != null) {
            searchOverlayClearButton.setVisibility(currentText.isEmpty() ? View.GONE : View.VISIBLE);
        }
        executeSearch(currentText);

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
        updateBackCallback();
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

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (searchRunnable != null) {
            searchHandler.removeCallbacks(searchRunnable);
        }
    }
}
