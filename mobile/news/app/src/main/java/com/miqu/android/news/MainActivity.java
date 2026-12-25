package com.miqu.android.news;

import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.coordinatorlayout.widget.CoordinatorLayout;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.ConcatAdapter;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.google.android.material.appbar.AppBarLayout;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.behavior.HideBottomViewOnScrollBehavior;
import com.google.android.material.bottomnavigation.BottomNavigationView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

public class MainActivity extends AppCompatActivity {

    private static final String KEY_ACTIVE_TAB = "active_tab";
    private static final String CACHE_FILE_NAME = "news_articles_cache.json";

    private MaterialToolbar toolbar;
    private SwipeRefreshLayout swipeRefresh;
    private RecyclerView recyclerView;
    private TextView emptyView;
    private View moreContainer;
    private TextView sourcesSummary;
    private TextView briefingSummary;
    private TextView cacheSummary;
    private BottomNavigationView bottomNav;

    private NewsAdapter newsAdapter;
    private NewsLoadFooterAdapter footerAdapter;
    private NewsFetcher newsFetcher;

    private int currentPage = 1;
    private boolean isLoading = false;
    private boolean hasMorePages = true;
    private String loadedSourcesKey = null;
    private int activeTabId = R.id.nav_feed;
    private OnBackPressedCallback backCallback;

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(KEY_ACTIVE_TAB, bottomNav != null ? bottomNav.getSelectedItemId() : activeTabId);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState != null) {
            activeTabId = savedInstanceState.getInt(KEY_ACTIVE_TAB, R.id.nav_feed);
        }
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_main);

        AppBarLayout appBar = findViewById(R.id.app_bar);
        toolbar = findViewById(R.id.toolbar);
        swipeRefresh = findViewById(R.id.news_swipe_refresh);
        recyclerView = findViewById(R.id.news_recycler_view);
        emptyView = findViewById(R.id.news_empty_view);
        moreContainer = findViewById(R.id.more_container);
        sourcesSummary = findViewById(R.id.more_sources_summary);
        briefingSummary = findViewById(R.id.more_briefing_summary);
        cacheSummary = findViewById(R.id.more_cache_summary);
        bottomNav = findViewById(R.id.bottom_nav);

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, windowInsets) -> {
            Insets bars = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars());
            appBar.setPadding(bars.left, bars.top, bars.right, 0);
            bottomNav.setPadding(bars.left, 0, bars.right, bars.bottom);
            return windowInsets;
        });

        setupFeed();
        setupMoreTab();
        setupBottomNav();
        setupBackHandling();
    }

    private void setupFeed() {
        newsAdapter = new NewsAdapter(new ArrayList<>());
        footerAdapter = new NewsLoadFooterAdapter();
        recyclerView.setLayoutManager(new LinearLayoutManager(this));
        recyclerView.setAdapter(new ConcatAdapter(newsAdapter, footerAdapter));
        recyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                if (dy > 0 && hasMorePages && !isLoading && !rv.canScrollVertically(1)) {
                    loadPage(++currentPage, false);
                }
            }
        });

        swipeRefresh.setOnRefreshListener(() -> {
            currentPage = 1;
            hasMorePages = true;
            loadPage(currentPage, true);
        });

        newsFetcher = new NewsFetcher(this);
        loadPage(currentPage, false);
    }

    private void setupMoreTab() {
        findViewById(R.id.more_sources).setOnClickListener(
                v -> startActivity(new Intent(this, SourcesActivity.class)));

        findViewById(R.id.more_briefing).setOnClickListener(
                v -> startActivity(new Intent(this, BriefingSettingsActivity.class)));

        findViewById(R.id.more_clear_cache).setOnClickListener(v -> {
            File cacheFile = new File(getCacheDir(), CACHE_FILE_NAME);
            if (cacheFile.exists() && cacheFile.delete()) {
                Toast.makeText(this, "Cache cleared", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "No cached articles", Toast.LENGTH_SHORT).show();
            }
            updateMoreSummaries();
        });

        findViewById(R.id.more_exit).setOnClickListener(v -> finishAffinity());

        TextView versionText = findViewById(R.id.more_version);
        try {
            String versionName = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            if (versionName != null && !versionName.isEmpty()) {
                versionText.setText("Version " + versionName);
            }
        } catch (PackageManager.NameNotFoundException ignored) {
        }
        updateMoreSummaries();
    }

    private void updateMoreSummaries() {
        if (sourcesSummary != null) {
            int count = NewsFetcher.getEnabledSourceCount(this);
            sourcesSummary.setText(count + (count == 1 ? " source enabled" : " sources enabled"));
        }
        if (briefingSummary != null) {
            String src = NewsFetcher.getBriefingSourceLabel(this);
            int n = NewsFetcher.getBriefingCount(this);
            String len = NewsFetcher.isBriefingIncludeSummary(this) ? "With summary" : "Headlines only";
            briefingSummary.setText(src + " • " + n + " headlines • " + len);
        }
        if (cacheSummary != null) {
            File cacheFile = new File(getCacheDir(), CACHE_FILE_NAME);
            cacheSummary.setText(cacheFile.exists()
                    ? "Remove locally cached articles"
                    : "No cached articles");
        }
    }

    private void setupBottomNav() {
        bottomNav.post(() -> {
            int h = bottomNav.getHeight();
            recyclerView.setPadding(
                    recyclerView.getPaddingLeft(),
                    recyclerView.getPaddingTop(),
                    recyclerView.getPaddingRight(),
                    h);
            moreContainer.setPadding(0, 0, 0, h);
        });

        bottomNav.setOnItemSelectedListener(item -> {
            int id = item.getItemId();
            activeTabId = id;
            boolean showMore = id == R.id.nav_more;
            swipeRefresh.setVisibility(showMore ? View.GONE : View.VISIBLE);
            moreContainer.setVisibility(showMore ? View.VISIBLE : View.GONE);
            emptyView.setVisibility(!showMore && newsAdapter.getItemCount() == 0 && !isLoading
                    ? View.VISIBLE : View.GONE);
            toolbar.setTitle(showMore ? "More" : "News");
            if (showMore) {
                updateMoreSummaries();
            }
            slideUpBottomNav();
            updateBackCallback();
            return true;
        });
        bottomNav.setSelectedItemId(activeTabId);
    }

    private void setupBackHandling() {
        backCallback = new OnBackPressedCallback(false) {
            @Override
            public void handleOnBackPressed() {
                if (activeTabId != R.id.nav_feed) {
                    bottomNav.setSelectedItemId(R.id.nav_feed);
                } else {
                    updateBackCallback();
                }
            }
        };
        getOnBackPressedDispatcher().addCallback(this, backCallback);
        updateBackCallback();
    }

    private void updateBackCallback() {
        if (backCallback != null) {
            backCallback.setEnabled(activeTabId != R.id.nav_feed);
        }
    }

    private void slideUpBottomNav() {
        ViewGroup.LayoutParams lp = bottomNav.getLayoutParams();
        if (lp instanceof CoordinatorLayout.LayoutParams) {
            CoordinatorLayout.Behavior<?> behavior = ((CoordinatorLayout.LayoutParams) lp).getBehavior();
            if (behavior instanceof HideBottomViewOnScrollBehavior) {
                @SuppressWarnings("unchecked")
                HideBottomViewOnScrollBehavior<View> hideBehavior =
                        (HideBottomViewOnScrollBehavior<View>) behavior;
                hideBehavior.slideUp(bottomNav);
            }
        }
    }

    private void loadPage(int page, boolean forceRefresh) {
        if (newsFetcher == null) return;
        isLoading = true;
        loadedSourcesKey = NewsFetcher.getEnabledSourcesKey(this);
        if (page > 1) {
            footerAdapter.setLoadingMore(true);
        }
        emptyView.setVisibility(View.GONE);

        newsFetcher.fetchNewsAsync(page, forceRefresh, new NewsFetcher.NewsFetchCallback() {
            @Override
            public void onNewsFetched(List<NewsArticle> articles, boolean hasMore, boolean fromCache) {
                if (isFinishing() || isDestroyed()) return;
                isLoading = false;
                hasMorePages = hasMore;
                swipeRefresh.setRefreshing(false);
                footerAdapter.setLoadingMore(false);
                if (articles != null && !articles.isEmpty()) {
                    if (page == 1) {
                        newsAdapter.setArticles(articles);
                    } else {
                        newsAdapter.addArticles(articles);
                    }
                } else if (page == 1) {
                    newsAdapter.setArticles(new ArrayList<>());
                }
                if (activeTabId == R.id.nav_feed) {
                    emptyView.setVisibility(newsAdapter.getItemCount() == 0 ? View.VISIBLE : View.GONE);
                }
                updateMoreSummaries();
            }

            @Override
            public void onError(String message) {
                if (isFinishing() || isDestroyed()) return;
                isLoading = false;
                swipeRefresh.setRefreshing(false);
                footerAdapter.setLoadingMore(false);
                if (activeTabId == R.id.nav_feed && newsAdapter.getItemCount() == 0) {
                    emptyView.setVisibility(View.VISIBLE);
                }
                if (message != null && !message.isEmpty()) {
                    Toast.makeText(MainActivity.this, message, Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateMoreSummaries();
        String currentSourcesKey = NewsFetcher.getEnabledSourcesKey(this);
        if (loadedSourcesKey != null && !loadedSourcesKey.equals(currentSourcesKey) && !isLoading) {
            currentPage = 1;
            hasMorePages = true;
            loadPage(1, false);
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (newsFetcher != null) {
            newsFetcher.shutdown();
        }
    }
}
