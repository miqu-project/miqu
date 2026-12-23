package com.miqu.android.recitation;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.animation.PathInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.GravityCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.miqu.android.recitation.data.UnifiedSearchRepository;
import com.miqu.android.recitation.databinding.ActivityMainBinding;
import com.miqu.android.recitation.model.SearchSuggestion;
import com.miqu.android.recitation.ui.favorites.FavoritesFragment;
import com.miqu.android.recitation.ui.lexicon.RootDetailActivity;
import com.miqu.android.recitation.ui.more.AboutActivity;
import com.miqu.android.recitation.ui.learn.LearnFragment;
import com.miqu.android.recitation.ui.more.MoreFragment;
import com.miqu.android.recitation.ui.reader.ReaderActivity;
import com.miqu.android.recitation.ui.settings.SettingsActivity;
import com.miqu.android.recitation.ui.search.SemanticSearchActivity;
import com.miqu.android.recitation.ui.search.SearchSuggestionAdapter;
import com.miqu.android.recitation.ui.surah.SurahListFragment;

import java.util.List;

public class MainActivity extends AppCompatActivity {

    private ActivityMainBinding binding;
    private UnifiedSearchRepository searchRepo;
    private SearchSuggestionAdapter searchAdapter;

    private final Handler searchHandler = new Handler(Looper.getMainLooper());
    private Runnable searchRunnable;
    private boolean isSearchOverlayOpen = false;
    private OnBackPressedCallback backCallback;

    private Fragment surahListFragment;
    private Fragment favoritesFragment;
    private Fragment learnFragment;
    private Fragment moreFragment;
    private Fragment activeFragment;

    private View[] navTabs;
    private android.widget.ImageView[] navIcons;
    private android.widget.TextView[] navLabels;
    private int[] navTabIds;

    private final ActivityResultLauncher<String> notificationPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> { });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        binding = ActivityMainBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS);
        }

        searchRepo = new UnifiedSearchRepository(this);

        final int baseSearchMargin = Math.round(4 * getResources().getDisplayMetrics().density);
        final int baseListPad = Math.round(8 * getResources().getDisplayMetrics().density);
        final int scrimFadePx = Math.round(14 * getResources().getDisplayMetrics().density);
        int bgColor = com.google.android.material.color.MaterialColors.getColor(
                binding.statusBarScrim, com.google.android.material.R.attr.colorSurface, android.graphics.Color.BLACK);
        int topAlpha = androidx.core.graphics.ColorUtils.setAlphaComponent(bgColor, 220);
        int midAlpha = androidx.core.graphics.ColorUtils.setAlphaComponent(bgColor, 140);
        binding.statusBarScrim.setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{topAlpha, midAlpha, android.graphics.Color.TRANSPARENT}
        ));

        ViewCompat.setOnApplyWindowInsetsListener(binding.coordinatorLayout, (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            Insets imeInsets = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime());
            v.setPadding(systemBars.left, 0, systemBars.right, 0);
            android.view.ViewGroup.LayoutParams scrimLp = binding.statusBarScrim.getLayoutParams();
            scrimLp.height = systemBars.top + scrimFadePx;
            binding.statusBarScrim.setLayoutParams(scrimLp);
            if (binding.searchBarContainer.getLayoutParams() instanceof android.view.ViewGroup.MarginLayoutParams) {
                android.view.ViewGroup.MarginLayoutParams lp =
                        (android.view.ViewGroup.MarginLayoutParams) binding.searchBarContainer.getLayoutParams();
                lp.topMargin = baseSearchMargin + systemBars.top;
                binding.searchBarContainer.setLayoutParams(lp);
            }
            binding.searchOverlay.setPadding(0, systemBars.top, 0, 0);
            binding.recyclerSearchResults.setPadding(
                    0,
                    baseListPad,
                    0,
                    Math.max(systemBars.bottom, imeInsets.bottom) + baseListPad * 2
            );
            return insets;
        });

        final int baseNavBottomPad = Math.round(12 * getResources().getDisplayMetrics().density);
        ViewCompat.setOnApplyWindowInsetsListener(binding.bottomNavigation, (v, insets) -> {
            Insets navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars());
            v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(), baseNavBottomPad + navBars.bottom);
            return insets;
        });

        setupSearch();

        setupBackHandling();

        if (savedInstanceState == null) {
            surahListFragment = new SurahListFragment();
            favoritesFragment = new FavoritesFragment();
            learnFragment = new LearnFragment();
            moreFragment = new MoreFragment();
            switchFragment(surahListFragment, "SURAHS");
        } else {
            surahListFragment = getOrCreateFragment("SURAHS", SurahListFragment::new);
            favoritesFragment = getOrCreateFragment("FAVORITES", FavoritesFragment::new);
            learnFragment = getOrCreateFragment("LEARN", LearnFragment::new);
            moreFragment = getOrCreateFragment("MORE", MoreFragment::new);
            for (Fragment f : getSupportFragmentManager().getFragments()) {
                if (f != null && !f.isHidden()) {
                    activeFragment = f;
                    break;
                }
            }
        }

        setupFloatingNav();
        int initialTabId = R.id.nav_tab_surahs;
        if (activeFragment == favoritesFragment) {
            initialTabId = R.id.nav_tab_favorites;
        } else if (activeFragment == learnFragment) {
            initialTabId = R.id.nav_tab_learn;
        } else if (activeFragment == moreFragment) {
            initialTabId = R.id.nav_tab_more;
        }
        updateFloatingNavSelection(initialTabId, false);
        updateBackCallback();

        handleSearchIntent(getIntent());
    }

    private void setupBackHandling() {
        backCallback = new OnBackPressedCallback(false) {
            @Override
            public void handleOnBackPressed() {
                if (isSearchOverlayOpen) {
                    hideSearchOverlay();
                    return;
                }
                if (activeFragment != null && activeFragment != surahListFragment) {
                    selectNavTab(R.id.nav_tab_surahs, true);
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
        boolean notOnHome = activeFragment != null && activeFragment != surahListFragment;
        backCallback.setEnabled(isSearchOverlayOpen || notOnHome);
    }

    private void setupFloatingNav() {
        navTabs = new View[]{
                binding.navTabSurahs,
                binding.navTabFavorites,
                binding.navTabLearn,
                binding.navTabMore
        };
        navIcons = new android.widget.ImageView[]{
                binding.navIconSurahs,
                binding.navIconFavorites,
                binding.navIconLearn,
                binding.navIconMore
        };
        navLabels = new android.widget.TextView[]{
                binding.navLabelSurahs,
                binding.navLabelFavorites,
                binding.navLabelLearn,
                binding.navLabelMore
        };
        navTabIds = new int[]{
                R.id.nav_tab_surahs,
                R.id.nav_tab_favorites,
                R.id.nav_tab_learn,
                R.id.nav_tab_more
        };

        for (int i = 0; i < navTabs.length; i++) {
            final int tabId = navTabIds[i];
            navTabs[i].setOnClickListener(v -> selectNavTab(tabId, true));
        }
    }

    private void selectNavTab(int id, boolean animate) {
        slideUpBottomNav();
        if (id == R.id.nav_tab_surahs) {
            switchFragment(surahListFragment, "SURAHS");
        } else if (id == R.id.nav_tab_favorites) {
            switchFragment(favoritesFragment, "FAVORITES");
        } else if (id == R.id.nav_tab_learn) {
            switchFragment(learnFragment, "LEARN");
        } else if (id == R.id.nav_tab_more) {
            switchFragment(moreFragment, "MORE");
        }
        updateFloatingNavSelection(id, animate);
    }

    private void updateFloatingNavSelection(int activeTabId, boolean animate) {
        if (navTabs == null || navIcons == null || navLabels == null) return;
        if (binding != null && binding.floatingNavPill != null) {
            androidx.transition.TransitionManager.endTransitions(binding.floatingNavPill);
            if (animate && binding.floatingNavPill.isLaidOut()) {
                androidx.transition.ChangeBounds transition = new androidx.transition.ChangeBounds();
                transition.setDuration(170);
                transition.setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f));
                androidx.transition.TransitionManager.beginDelayedTransition(binding.floatingNavPill, transition);
            }
        }
        int activeTextColor = com.google.android.material.color.MaterialColors.getColor(
                this, com.google.android.material.R.attr.colorOnSecondaryContainer, android.graphics.Color.BLACK);
        int inactiveTextColor = com.google.android.material.color.MaterialColors.getColor(
                this, com.google.android.material.R.attr.colorOnSurfaceVariant, android.graphics.Color.GRAY);
        for (int i = 0; i < navTabs.length; i++) {
            boolean isActive = (navTabIds[i] == activeTabId);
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

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleSearchIntent(intent);
    }

    private void slideUpBottomNav() {
        if (binding == null) return;
        android.view.ViewGroup.LayoutParams lp = binding.bottomNavigation.getLayoutParams();
        if (lp instanceof androidx.coordinatorlayout.widget.CoordinatorLayout.LayoutParams) {
            androidx.coordinatorlayout.widget.CoordinatorLayout.Behavior<?> behavior =
                    ((androidx.coordinatorlayout.widget.CoordinatorLayout.LayoutParams) lp).getBehavior();
            if (behavior instanceof com.google.android.material.behavior.HideBottomViewOnScrollBehavior) {
                @SuppressWarnings("unchecked")
                com.google.android.material.behavior.HideBottomViewOnScrollBehavior<android.view.View> hideBehavior =
                        (com.google.android.material.behavior.HideBottomViewOnScrollBehavior<android.view.View>) behavior;
                hideBehavior.slideUp(binding.bottomNavigation);
            }
        }
    }

    private void handleSearchIntent(Intent intent) {
        if (intent == null) return;
        String query = intent.getStringExtra("search_query");
        if (query == null) return;
        binding.searchOverlay.post(() -> {
            binding.searchOverlayInput.setText(query);
            binding.searchOverlayInput.setSelection(query.length());
            showSearchOverlay();
        });
    }

    private void setupSearch() {
        searchAdapter = new SearchSuggestionAdapter(this::handleSuggestionClick);
        binding.recyclerSearchResults.setLayoutManager(new LinearLayoutManager(this));
        binding.recyclerSearchResults.setAdapter(searchAdapter);

        binding.floatingSearchButton.setOnClickListener(v -> showSearchOverlay());
        binding.searchOverlayBackButton.setOnClickListener(v -> hideSearchOverlay());
        binding.searchOverlayClearButton.setOnClickListener(v -> {
            binding.searchOverlayInput.setText("");
            binding.searchOverlayInput.requestFocus();
            showKeyboard(binding.searchOverlayInput);
        });

        binding.searchOverlayInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                String q = s != null ? s.toString() : "";
                binding.searchOverlayClearButton.setVisibility(q.isEmpty() ? View.GONE : View.VISIBLE);
                if (searchRunnable != null) {
                    searchHandler.removeCallbacks(searchRunnable);
                }
                searchRunnable = () -> executeSearch(q);
                searchHandler.postDelayed(searchRunnable, 200);
            }
        });

        binding.searchOverlayInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                String q = binding.searchOverlayInput.getText() != null
                        ? binding.searchOverlayInput.getText().toString().trim()
                        : "";
                if (!q.isEmpty()) {
                    hideSearchOverlay();
                    Intent intent = new Intent(this, SemanticSearchActivity.class);
                    intent.putExtra(SemanticSearchActivity.EXTRA_QUERY, q);
                    startActivity(intent);
                }
                return true;
            }
            return false;
        });
    }

    private void showSearchOverlay() {
        if (binding == null) return;
        isSearchOverlayOpen = true;
        updateBackCallback();
        String currentText = binding.searchOverlayInput.getText() != null
                ? binding.searchOverlayInput.getText().toString()
                : "";
        binding.searchOverlayClearButton.setVisibility(currentText.isEmpty() ? View.GONE : View.VISIBLE);
        executeSearch(currentText);

        binding.searchOverlay.animate().cancel();
        float startX = binding.searchOverlay.getWidth() > 0
                ? binding.searchOverlay.getWidth()
                : getResources().getDisplayMetrics().widthPixels;
        binding.searchOverlay.setTranslationX(startX);
        binding.searchOverlay.setAlpha(0.92f);
        binding.searchOverlay.setVisibility(View.VISIBLE);
        binding.searchOverlay.animate()
                .translationX(0f)
                .alpha(1f)
                .setDuration(240)
                .setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f))
                .withEndAction(() -> {
                    if (isSearchOverlayOpen && binding != null) {
                        binding.searchOverlayInput.requestFocus();
                        binding.searchOverlayInput.setSelection(binding.searchOverlayInput.getText().length());
                        showKeyboard(binding.searchOverlayInput);
                    }
                })
                .start();
    }

    private void hideSearchOverlay() {
        if (binding == null || !isSearchOverlayOpen) return;
        isSearchOverlayOpen = false;
        updateBackCallback();
        hideKeyboard();
        binding.searchOverlay.animate().cancel();
        float endX = binding.searchOverlay.getWidth() > 0
                ? binding.searchOverlay.getWidth()
                : getResources().getDisplayMetrics().widthPixels;
        binding.searchOverlay.animate()
                .translationX(endX)
                .alpha(0.9f)
                .setDuration(190)
                .setInterpolator(new PathInterpolator(0.4f, 0f, 1f, 1f))
                .withEndAction(() -> {
                    if (!isSearchOverlayOpen && binding != null) {
                        binding.searchOverlay.setVisibility(View.GONE);
                        binding.searchOverlay.setTranslationX(0f);
                        binding.searchOverlay.setAlpha(1f);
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

    private void executeSearch(String query) {
        String q = query == null ? "" : query.trim();
        if (!q.isEmpty()) {
            binding.progressSearch.setVisibility(View.VISIBLE);
        }
        new Thread(() -> {
            List<SearchSuggestion> results = searchRepo.search(q);
            runOnUiThread(() -> {
                binding.progressSearch.setVisibility(View.GONE);
                searchAdapter.submitList(results);
                binding.textNoResults.setVisibility(
                        (results.isEmpty() && !q.isEmpty()) ? View.VISIBLE : View.GONE);
            });
        }, "unified-search").start();
    }

    private void handleSuggestionClick(SearchSuggestion item) {
        if (item instanceof SearchSuggestion.SurahItem) {
            SearchSuggestion.SurahItem surahItem = (SearchSuggestion.SurahItem) item;
            Intent intent = new Intent(this, ReaderActivity.class);
            intent.putExtra(ReaderActivity.EXTRA_SURAH_ID, surahItem.surah.id);
            intent.putExtra(ReaderActivity.EXTRA_SURAH_NAME, surahItem.surah.name);
            intent.putExtra(ReaderActivity.EXTRA_SURAH_TRANSLITERATION, surahItem.surah.transliteration);
            intent.putExtra(ReaderActivity.EXTRA_TOTAL_VERSES, surahItem.surah.totalVerses);
            hideSearchOverlay();
            startActivity(intent);
        } else if (item instanceof SearchSuggestion.AyahJumpItem) {
            SearchSuggestion.AyahJumpItem jump = (SearchSuggestion.AyahJumpItem) item;
            Intent intent = new Intent(this, ReaderActivity.class);
            intent.putExtra(ReaderActivity.EXTRA_SURAH_ID, jump.surahId);
            intent.putExtra(ReaderActivity.EXTRA_SURAH_NAME, jump.surahName);
            intent.putExtra(ReaderActivity.EXTRA_SURAH_TRANSLITERATION, jump.surahName);
            intent.putExtra(ReaderActivity.EXTRA_TOTAL_VERSES, jump.totalVerses);
            intent.putExtra(ReaderActivity.EXTRA_TARGET_VERSE, jump.ayahNumber);
            hideSearchOverlay();
            startActivity(intent);
        } else if (item instanceof SearchSuggestion.VerseTextItem) {
            SearchSuggestion.VerseTextItem vt = (SearchSuggestion.VerseTextItem) item;
            Intent intent = new Intent(this, ReaderActivity.class);
            intent.putExtra(ReaderActivity.EXTRA_SURAH_ID, vt.verse.surahNumber);
            intent.putExtra(ReaderActivity.EXTRA_SURAH_NAME, vt.surahName);
            intent.putExtra(ReaderActivity.EXTRA_SURAH_TRANSLITERATION, vt.surahName);
            intent.putExtra(ReaderActivity.EXTRA_TARGET_VERSE, vt.verse.verseNumber);
            if (vt.translationKey != null) {
                intent.putExtra(ReaderActivity.EXTRA_OVERRIDE_TRANSLATION, vt.translationKey);
                intent.putExtra(ReaderActivity.EXTRA_FORCE_SHOW_TRANSLATION, true);
                intent.putExtra(ReaderActivity.EXTRA_FORCE_HIDE_ARABIC, true);
            } else if ("Arabic".equals(vt.translationMarker)) {
                intent.putExtra(ReaderActivity.EXTRA_FORCE_SHOW_ARABIC, true);
            }
            hideSearchOverlay();
            startActivity(intent);
        } else if (item instanceof SearchSuggestion.RootItem) {
            SearchSuggestion.RootItem ri = (SearchSuggestion.RootItem) item;
            Intent intent = new Intent(this, RootDetailActivity.class);
            intent.putExtra(RootDetailActivity.EXTRA_ROOT, ri.rootEntry.root);
            intent.putExtra(RootDetailActivity.EXTRA_DEFINITION, ri.rootEntry.definition);
            hideSearchOverlay();
            startActivity(intent);
        }
    }

    private Fragment getOrCreateFragment(String tag, java.util.function.Supplier<Fragment> factory) {
        Fragment existing = getSupportFragmentManager().findFragmentByTag(tag);
        return existing != null ? existing : factory.get();
    }

    private void switchFragment(Fragment fragment, String tag) {
        if (activeFragment == fragment || fragment == null) return;
        androidx.fragment.app.FragmentTransaction tx = getSupportFragmentManager().beginTransaction();
        if (activeFragment != null) {
            tx.hide(activeFragment);
        }
        if (!fragment.isAdded()) {
            tx.add(R.id.nav_host_fragment, fragment, tag);
        } else {
            tx.show(fragment);
        }
        tx.commit();
        activeFragment = fragment;
        updateBackCallback();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (searchRunnable != null) {
            searchHandler.removeCallbacks(searchRunnable);
        }
    }
}
