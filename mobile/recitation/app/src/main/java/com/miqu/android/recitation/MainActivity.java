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
import android.view.inputmethod.EditorInfo;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.google.android.material.search.SearchView;
import com.miqu.android.recitation.data.UnifiedSearchRepository;
import com.miqu.android.recitation.databinding.ActivityMainBinding;
import com.miqu.android.recitation.model.SearchSuggestion;
import com.miqu.android.recitation.ui.favorites.FavoritesFragment;
import com.miqu.android.recitation.ui.lexicon.RootDetailActivity;
import com.miqu.android.recitation.ui.more.MoreFragment;
import com.miqu.android.recitation.ui.more.SpecialFragment;
import com.miqu.android.recitation.ui.reader.ReaderActivity;
import com.miqu.android.recitation.ui.search.DeepSearchActivity;
import com.miqu.android.recitation.ui.search.SearchSuggestionAdapter;
import com.miqu.android.recitation.ui.surah.SurahListFragment;

import java.util.List;

public class MainActivity extends AppCompatActivity {

    private ActivityMainBinding binding;
    private UnifiedSearchRepository searchRepo;
    private SearchSuggestionAdapter searchAdapter;

    private final Handler searchHandler = new Handler(Looper.getMainLooper());
    private Runnable searchRunnable;

    private final SurahListFragment surahListFragment = new SurahListFragment();
    private final FavoritesFragment favoritesFragment = new FavoritesFragment();
    private final SpecialFragment specialFragment = new SpecialFragment();
    private final MoreFragment moreFragment = new MoreFragment();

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

        ViewCompat.setOnApplyWindowInsetsListener(binding.appBarLayout, (v, insets) -> {
            Insets statusBars = insets.getInsets(WindowInsetsCompat.Type.statusBars());
            v.setPadding(v.getPaddingLeft(), statusBars.top, v.getPaddingRight(), v.getPaddingBottom());
            return insets;
        });

        ViewCompat.setOnApplyWindowInsetsListener(binding.bottomNavigation, (v, insets) -> {
            Insets navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars());
            v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(), navBars.bottom);
            return insets;
        });

        setupSearch();

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (binding.searchView.isShowing()) {
                    binding.searchView.hide();
                } else {
                    setEnabled(false);
                    getOnBackPressedDispatcher().onBackPressed();
                }
            }
        });

        if (savedInstanceState == null) {
            switchFragment(surahListFragment);
        }

        binding.bottomNavigation.setOnItemSelectedListener(item -> {
            int id = item.getItemId();
            if (id == R.id.nav_surahs) {
                switchFragment(surahListFragment);
                return true;
            } else if (id == R.id.nav_favorites) {
                switchFragment(favoritesFragment);
                return true;
            } else if (id == R.id.nav_special) {
                switchFragment(specialFragment);
                return true;
            } else if (id == R.id.nav_more) {
                switchFragment(moreFragment);
                return true;
            }
            return false;
        });

        handleSearchIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleSearchIntent(intent);
    }

    private void handleSearchIntent(Intent intent) {
        if (intent == null) return;
        String query = intent.getStringExtra("search_query");
        if (query == null) return;
        binding.searchBar.post(() -> {
            binding.searchView.show();
            binding.searchView.setText(query);
            binding.searchView.getEditText().setSelection(query.length());
        });
    }

    private void setupSearch() {
        binding.searchView.setupWithSearchBar(binding.searchBar);

        searchAdapter = new SearchSuggestionAdapter(this::handleSuggestionClick);
        binding.recyclerSearchResults.setLayoutManager(new LinearLayoutManager(this));
        binding.recyclerSearchResults.setAdapter(searchAdapter);

        binding.searchView.getEditText().addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                String q = s != null ? s.toString() : "";
                if (searchRunnable != null) {
                    searchHandler.removeCallbacks(searchRunnable);
                }
                searchRunnable = () -> executeSearch(q);
                searchHandler.postDelayed(searchRunnable, 200);
            }
        });

        binding.searchView.addTransitionListener((searchView, previousState, newState) -> {
            if (newState == SearchView.TransitionState.SHOWN) {
                executeSearch(binding.searchView.getText().toString());
            }
        });

        binding.searchView.getEditText().setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                String q = binding.searchView.getText().toString().trim();
                if (!q.isEmpty()) {
                    binding.searchView.hide();
                    Intent intent = new Intent(this, DeepSearchActivity.class);
                    intent.putExtra(DeepSearchActivity.EXTRA_QUERY, q);
                    startActivity(intent);
                }
                return true;
            }
            return false;
        });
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
            binding.searchView.hide();
            startActivity(intent);
        } else if (item instanceof SearchSuggestion.AyahJumpItem) {
            SearchSuggestion.AyahJumpItem jump = (SearchSuggestion.AyahJumpItem) item;
            Intent intent = new Intent(this, ReaderActivity.class);
            intent.putExtra(ReaderActivity.EXTRA_SURAH_ID, jump.surahId);
            intent.putExtra(ReaderActivity.EXTRA_SURAH_NAME, jump.surahName);
            intent.putExtra(ReaderActivity.EXTRA_SURAH_TRANSLITERATION, jump.surahName);
            intent.putExtra(ReaderActivity.EXTRA_TOTAL_VERSES, jump.totalVerses);
            intent.putExtra(ReaderActivity.EXTRA_TARGET_VERSE, jump.ayahNumber);
            binding.searchView.hide();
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
            } else if ("Arabic".equals(vt.translationMarker)) {
                intent.putExtra(ReaderActivity.EXTRA_FORCE_SHOW_ARABIC, true);
            }
            binding.searchView.hide();
            startActivity(intent);
        } else if (item instanceof SearchSuggestion.RootItem) {
            SearchSuggestion.RootItem ri = (SearchSuggestion.RootItem) item;
            Intent intent = new Intent(this, RootDetailActivity.class);
            intent.putExtra(RootDetailActivity.EXTRA_ROOT, ri.rootEntry.root);
            intent.putExtra(RootDetailActivity.EXTRA_DEFINITION, ri.rootEntry.definition);
            binding.searchView.hide();
            startActivity(intent);
        }
    }

    private void switchFragment(Fragment fragment) {
        getSupportFragmentManager().beginTransaction()
                .replace(R.id.nav_host_fragment, fragment)
                .commit();
    }
}
