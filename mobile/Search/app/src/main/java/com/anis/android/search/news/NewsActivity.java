package com.anis.android.search.news;

import android.os.Bundle;
import android.view.View;
import android.widget.ProgressBar;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.anis.android.search.R;
import com.google.android.material.appbar.CollapsingToolbarLayout;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import java.util.ArrayList;

public class NewsActivity extends AppCompatActivity {
    private NewsAdapter newsAdapter;
    private NewsFetcher newsFetcher;
    private RecyclerView newsRecyclerView;
    private LinearProgressIndicator progressBar;
    private int currentPage = 1;
    private boolean isLoading = false;


    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_news);
        newsFetcher = new NewsFetcher();
        initializeNewsRecyclerView();
        progressBar = findViewById(R.id.progress_bar);
        loadNews(currentPage);
    }

    private void initializeNewsRecyclerView() {

        newsRecyclerView = findViewById(R.id.news_recycler_view);



        newsRecyclerView.setLayoutManager(new LinearLayoutManager(this));
        newsAdapter = new NewsAdapter(new ArrayList<>());
        newsRecyclerView.setAdapter(newsAdapter);

        newsRecyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                if (!recyclerView.canScrollVertically(1) && !isLoading) {
                    loadNews(++currentPage);
                }
            }
        });
    }

    private void loadNews(int page) {
        isLoading = true;
        progressBar.setVisibility(View.VISIBLE); // Show progress bar when loading news

        newsFetcher.fetchNewsAsync(page, articles -> {
            if (articles != null && !articles.isEmpty()) {
                newsAdapter.addArticles(articles);
            }

            isLoading = false;
            progressBar.setVisibility(View.GONE); // Hide progress bar after loading is complete
        });
    }

}
