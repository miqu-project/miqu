package com.anis.android.search.news;

import android.os.Handler;
import android.os.Looper;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class NewsFetcher {

    public interface NewsFetchCallback {
        void onNewsFetched(List<NewsArticle> articles);
    }

    private ExecutorService executorService = Executors.newSingleThreadExecutor();
    private static final String AJAX_URL = "https://ddnews.gov.in/wp-admin/admin-ajax.php";

    public void fetchNewsAsync(int page, NewsFetchCallback callback) {
        executorService.execute(() -> {
            List<NewsArticle> articles = new ArrayList<>();
            try {
                // Set up the URL connection for POST request
                URL url = new URL(AJAX_URL);
                HttpURLConnection connection = (HttpURLConnection) url.openConnection();
                connection.setRequestMethod("POST");
                connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
                connection.setDoOutput(true);

                // Define the POST request parameters
                String postData = "action=load_more_category_posts&page=" + page + "&category=top-stories&posts_per_page=10&lang=en";

//                String postData = "action=load_more_category_posts&page=" + page + "&category=top-stories&posts_per_page=10";
                try (OutputStream os = connection.getOutputStream()) {
                    byte[] input = postData.getBytes(StandardCharsets.UTF_8);
                    os.write(input, 0, input.length);
                }

                // Read and parse the response
                if (connection.getResponseCode() == HttpURLConnection.HTTP_OK) {
                    BufferedReader reader = new BufferedReader(new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8));
                    StringBuilder responseBuilder = new StringBuilder();
                    String line;
                    while ((line = reader.readLine()) != null) {
                        responseBuilder.append(line);
                    }

                    // Use Jsoup to parse HTML from the response
                    Document doc = Jsoup.parse(responseBuilder.toString());
                    Elements articleElements = doc.select("article");

                    for (Element element : articleElements) {
                        String title = element.select("a.text-decoration-none").text();
                        String link = element.select("a.text-decoration-none").attr("href");
                        String description = element.select("p.blogDisc").text();
                        String imageUrl = element.select("img").attr("src");
                        articles.add(new NewsArticle(title, link, description, imageUrl));
                    }
                }
                connection.disconnect();
            } catch (IOException e) {
                e.printStackTrace();
            }

            // Post the fetched articles to the main thread
            new Handler(Looper.getMainLooper()).post(() -> {
                if (callback != null) callback.onNewsFetched(articles);
            });
        });
    }
}















//import android.os.Handler;
//import android.os.Looper;
//import android.util.Log;
//
//import org.json.JSONArray;
//import org.json.JSONObject;
//
//import java.io.BufferedInputStream;
//import java.io.BufferedReader;
//import java.io.InputStream;
//import java.io.InputStreamReader;
//import java.net.HttpURLConnection;
//import java.net.URL;
//import java.util.ArrayList;
//import java.util.List;
//import java.util.concurrent.ExecutorService;
//import java.util.concurrent.Executors;
//import java.util.stream.Collectors;
//
//public class NewsFetcher {
//
//    // Define a callback interface to handle fetched news data
//    public interface NewsFetchCallback {
//        void onNewsFetched(List<NewsArticle> articles);
//    }
//
//    // ExecutorService for background execution
//    private ExecutorService executorService = Executors.newSingleThreadExecutor();
//
//    public void fetchNewsAsync(NewsFetchCallback callback) {
//        executorService.execute(() -> {
//            List<NewsArticle> articles = new ArrayList<>();
//            try {
//                String urlString = "https://api.worldnewsapi.com/search-news?source-countries=de&entities=LOC:Italy";
//                URL url = new URL(urlString);
//                HttpURLConnection urlConnection = (HttpURLConnection) url.openConnection();
//                InputStream in = new BufferedInputStream(urlConnection.getInputStream());
//                String response = new BufferedReader(new InputStreamReader(in))
//                        .lines().collect(Collectors.joining("\n"));
//
//                // Parse the JSON response
//                JSONObject jsonResponse = new JSONObject(response);
//                JSONArray articlesArray = jsonResponse.getJSONArray("results");
//
//                // Loop through each article in the results
//                for (int i = 0; i < articlesArray.length(); i++) {
//                    JSONObject article = articlesArray.getJSONObject(i);
//
//                    // Get details of each article
//                    String title = article.getString("title");
//                    String link = article.getString("link");
//                    String description = article.getString("description");
//                    String imageUrl = article.optString("image_url", ""); // Fetch image URL, default to empty if not found
//
//                    // Create a NewsArticle object and add it to the list
//                    articles.add(new NewsArticle(title, link, description, imageUrl));
//                }
//
//
//            } catch (Exception e) {
//                e.printStackTrace();
//            }
//
//            // Post result to main thread
//            new Handler(Looper.getMainLooper()).post(() -> {
//                if (callback != null) {
//                    callback.onNewsFetched(articles);
//                }
//            });
//        });
//    }
//}
