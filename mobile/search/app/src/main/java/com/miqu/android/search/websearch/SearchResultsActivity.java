package com.miqu.android.search.websearch;


import com.miqu.android.search.EdgeToEdgeHelper;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.appbar.MaterialToolbar;
import com.miqu.android.search.HttpClientProvider;
import com.miqu.android.search.R;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import okhttp3.Request;
import okhttp3.Response;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class SearchResultsActivity extends AppCompatActivity {
    private static final String TAG = "SearchResultsActivity";
    private static final int RESULTS_PER_PAGE = 10;

    private final ExecutorService executorService = Executors.newSingleThreadExecutor();
    private Handler mainHandler;
    private List<SearchResultItem> items = new ArrayList<>();
    private SearchResultsAdapter adapter;
    private int start = 1;
    private boolean isLoading = false;// Flag to prevent multiple loads
    private  String query;
    private String apiKey;
    private String engineId;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_search_results);

        EdgeToEdgeHelper.applyToolbarScreen(
                this,
                findViewById(R.id.main),
                findViewById(R.id.app_bar),
                findViewById(R.id.resultsRecyclerView),
                null
        );

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());

        RecyclerView recyclerView = findViewById(R.id.resultsRecyclerView);
        recyclerView.setLayoutManager(new LinearLayoutManager(this));

        mainHandler = new Handler(Looper.getMainLooper());
        adapter = new SearchResultsAdapter(this, items);
        recyclerView.setAdapter(adapter);

        Intent intent = getIntent();
        query = intent.getStringExtra("QUERY");
        if (query != null && !query.trim().isEmpty()) {
            toolbar.setTitle(query.trim());
        }
        apiKey = intent.getStringExtra("API_KEY");
        engineId = intent.getStringExtra("ENGINE_ID");

        loadResults(query, start);

        // Add scroll listener to implement infinite scroll
        recyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                super.onScrolled(recyclerView, dx, dy);
                LinearLayoutManager layoutManager = (LinearLayoutManager) recyclerView.getLayoutManager();
                if (layoutManager != null && layoutManager.findLastCompletelyVisibleItemPosition() == items.size() - 1 && !isLoading) {
                    // Load next page if the user has scrolled to the bottom and no load is currently in progress
                    start += RESULTS_PER_PAGE;
                    loadResults(query, start);
                }
            }
        });
    }

    private void loadResults(String query, int startIndex) {
        isLoading = true; // Set loading flag to true
        executorService.execute(() -> {
            String jsonResponse = getRawResults(query, startIndex);
            if (jsonResponse != null) {
                List<SearchResultItem> newItems = parseJsonResponse(jsonResponse);
                mainHandler.post(() -> {
                    items.addAll(newItems);
                    adapter.notifyDataSetChanged();
                    isLoading = false; // Reset loading flag after update

                    // Show a toast message when loading the next page is completed
//                    Toast.makeText(this, "Loaded page " + (startIndex / RESULTS_PER_PAGE + 1), Toast.LENGTH_SHORT).show();
                });
            } else {
                mainHandler.post(() -> {
                    Toast.makeText(this, "Failed to fetch results. Check API details or connectivity", Toast.LENGTH_SHORT).show();
                    isLoading = false; // Reset loading flag on failure
                });
            }
        });
    }

    private String getRawResults(String query, int startIndex) {
        if (apiKey == null || engineId == null || query == null) {
            return null;
        }
        String url = "https://www.googleapis.com/customsearch/v1" +
                "?key=" + android.net.Uri.encode(apiKey) +
                "&cx=" + android.net.Uri.encode(engineId) +
                "&q=" + android.net.Uri.encode(query) +
                "&start=" + startIndex;

        Request request = new Request.Builder()
                .url(url)
                .build();

        try (Response response = HttpClientProvider.getClient().newCall(request).execute()) {
            if (response.isSuccessful() && response.body() != null) {
                return response.body().string();
            } else {
                Log.e(TAG, "Error fetching search results: " + response);
            }
        } catch (IOException e) {
            Log.e(TAG, "Network error", e);
        }
        return null;
    }

    private List<SearchResultItem> parseJsonResponse(String jsonResponse) {
        List<SearchResultItem> newItems = new ArrayList<>();
        try {
            JsonObject jsonObject = JsonParser.parseString(jsonResponse).getAsJsonObject();
            JsonArray itemsArray = jsonObject.getAsJsonArray("items");
            if (itemsArray != null) {
                for (int i = 0; i < itemsArray.size(); i++) {
                    JsonObject itemObject = itemsArray.get(i).getAsJsonObject();
                    String title = itemObject.get("title").getAsString();
                    String displayLink = itemObject.get("displayLink").getAsString();
                    String snippet = itemObject.get("snippet").getAsString();
                    String link = itemObject.get("link").getAsString();

                    String thumbnail = null;
                    if (itemObject.has("pagemap") && itemObject.getAsJsonObject("pagemap").has("cse_thumbnail")) {
                        JsonArray cseThumbnailArray = itemObject.getAsJsonObject("pagemap").getAsJsonArray("cse_thumbnail");
                        if (cseThumbnailArray.size() > 0) {
                            thumbnail = cseThumbnailArray.get(0).getAsJsonObject().get("src").getAsString();
                        }
                    }

                    newItems.add(new SearchResultItem(title, displayLink, snippet, link, thumbnail));
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "Error parsing JSON response", e);
        }
        return newItems;
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        executorService.shutdownNow();
    }
}
