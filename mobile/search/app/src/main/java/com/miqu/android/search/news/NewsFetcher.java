package com.miqu.android.search.news;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.miqu.android.search.HttpClientProvider;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.parser.Parser;
import org.jsoup.select.Elements;

import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Fetches news articles over HTTPS using a pooled OkHttpClient with disk/memory caching.
 */
public class NewsFetcher {

    public interface NewsFetchCallback {
        void onNewsFetched(List<NewsArticle> articles, boolean hasMore, boolean fromCache);
        void onError(String message);
    }

    private static final String SETTINGS_PREFS_NAME = "SettingsPrefs";
    public static final String KEY_SOURCE_DD_NEWS = "news_source_dd_news";
    public static final String KEY_SOURCE_BBC_NEWS = "news_source_bbc_news";

    private static final String DD_NEWS_HOME = "https://ddnews.gov.in/en/";
    private static final String DD_NEWS_PAGE = "https://ddnews.gov.in/en/category/top-stories/page/%d/";
    private static final String DD_NEWS_RSS_FALLBACK =
            "https://news.google.com/rss/search?q=site:ddnews.gov.in+when:7d&hl=en-IN&gl=IN&ceid=IN:en";
    private static final String BBC_RSS_URL = "https://feeds.bbci.co.uk/news/rss.xml";
    private static final String CACHE_FILE_NAME = "news_articles_cache.json";
    private static final long CACHE_TTL_MS = 15 * 60 * 1000L; // 15 minutes

    private final Context appContext;
    private final ExecutorService executorService = Executors.newSingleThreadExecutor();
    private final ExecutorService fetchPool = Executors.newFixedThreadPool(2);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Gson gson = new Gson();
    private final OkHttpClient newsHttpClient;
    private volatile Call activeCall;

    private static final class CachedPayload {
        long timestamp;
        boolean hasMore;
        String sourcesKey;
        List<NewsArticle> articles;
    }

    public NewsFetcher(Context context) {
        this.appContext = context.getApplicationContext();
        this.newsHttpClient = HttpClientProvider.getCachedClient(this.appContext)
                .newBuilder()
                .connectTimeout(6, TimeUnit.SECONDS)
                .readTimeout(8, TimeUnit.SECONDS)
                .build();
    }

    public static String getEnabledSourcesKey(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(SETTINGS_PREFS_NAME, Context.MODE_PRIVATE);
        boolean ddEnabled = prefs.getBoolean(KEY_SOURCE_DD_NEWS, true);
        boolean bbcEnabled = prefs.getBoolean(KEY_SOURCE_BBC_NEWS, true);
        return (ddEnabled ? "dd," : "") + (bbcEnabled ? "bbc" : "");
    }

    public void fetchNewsAsync(int page, boolean forceRefresh, NewsFetchCallback callback) {
        executorService.execute(() -> {
            SharedPreferences prefs = appContext.getSharedPreferences(SETTINGS_PREFS_NAME, Context.MODE_PRIVATE);
            boolean ddEnabled = prefs.getBoolean(KEY_SOURCE_DD_NEWS, true);
            boolean bbcEnabled = prefs.getBoolean(KEY_SOURCE_BBC_NEWS, true);
            String sourcesKey = (ddEnabled ? "dd," : "") + (bbcEnabled ? "bbc" : "");

            if (!ddEnabled && !bbcEnabled) {
                mainHandler.post(() -> {
                    if (callback != null) {
                        callback.onNewsFetched(new ArrayList<>(), false, false);
                    }
                });
                return;
            }

            if (page == 1 && !forceRefresh) {
                CachedPayload cached = readCache();
                if (cached != null
                        && sourcesKey.equals(cached.sourcesKey)
                        && cached.articles != null
                        && !cached.articles.isEmpty()
                        && (System.currentTimeMillis() - cached.timestamp) < CACHE_TTL_MS) {
                    mainHandler.post(() -> {
                        if (callback != null) {
                            callback.onNewsFetched(cached.articles, cached.hasMore, true);
                        }
                    });
                    return;
                }
            }

            try {
                Future<List<NewsArticle>> ddFuture = ddEnabled
                        ? fetchPool.submit(() -> fetchDdNewsWithFallback(page))
                        : null;
                Future<List<NewsArticle>> bbcFuture = (bbcEnabled && page == 1)
                        ? fetchPool.submit(this::fetchBbcRss)
                        : null;

                List<NewsArticle> ddArticles = new ArrayList<>();
                List<NewsArticle> bbcArticles = new ArrayList<>();
                Exception lastError = null;
                boolean ddUsedDirect = false;

                if (ddFuture != null) {
                    try {
                        List<NewsArticle> result = ddFuture.get();
                        if (result != null) {
                            ddArticles.addAll(result);
                            ddUsedDirect = !ddArticles.isEmpty();
                        }
                    } catch (Exception e) {
                        lastError = e;
                    }
                }

                if (bbcFuture != null) {
                    try {
                        List<NewsArticle> result = bbcFuture.get();
                        if (result != null) {
                            bbcArticles.addAll(result);
                        }
                    } catch (Exception e) {
                        lastError = e;
                    }
                }

                List<NewsArticle> combined = mergeArticles(ddArticles, bbcArticles);
                boolean ddSupportsPaging = !ddArticles.isEmpty()
                        && !ddArticles.get(0).getLink().contains("news.google.com");
                boolean hasMore = ddSupportsPaging;

                if (!combined.isEmpty()) {
                    if (page == 1) {
                        writeCache(combined, hasMore, sourcesKey);
                    }
                    final boolean finalHasMore = hasMore;
                    mainHandler.post(() -> {
                        if (callback != null) callback.onNewsFetched(combined, finalHasMore, false);
                    });
                    return;
                }

                if (page == 1 && deliverStaleCacheIfPresent(sourcesKey, callback)) {
                    return;
                }

                if (lastError != null) {
                    throw new IOException(lastError);
                }

                mainHandler.post(() -> {
                    if (callback != null) callback.onError("No news articles available right now.");
                });
            } catch (IOException e) {
                if (page == 1 && deliverStaleCacheIfPresent(sourcesKey, callback)) {
                    return;
                }
                mainHandler.post(() -> {
                    if (callback != null) {
                        callback.onError("Could not load news. Please check your internet connection.");
                    }
                });
            }
        });
    }

    private boolean deliverStaleCacheIfPresent(String sourcesKey, NewsFetchCallback callback) {
        CachedPayload stale = readCache();
        if (stale != null
                && sourcesKey.equals(stale.sourcesKey)
                && stale.articles != null
                && !stale.articles.isEmpty()) {
            mainHandler.post(() -> {
                if (callback != null) {
                    callback.onNewsFetched(stale.articles, stale.hasMore, true);
                }
            });
            return true;
        }
        return false;
    }

    private List<NewsArticle> mergeArticles(List<NewsArticle> primary, List<NewsArticle> secondary) {
        List<NewsArticle> merged = new ArrayList<>(primary.size() + secondary.size());
        int max = Math.max(primary.size(), secondary.size());
        for (int i = 0; i < max; i++) {
            if (i < primary.size()) {
                merged.add(primary.get(i));
            }
            if (i < secondary.size()) {
                merged.add(secondary.get(i));
            }
        }
        return merged;
    }

    private List<NewsArticle> fetchDdNewsWithFallback(int page) throws IOException {
        try {
            List<NewsArticle> direct = fetchDdNews(page);
            if (!direct.isEmpty()) {
                return direct;
            }
        } catch (IOException e) {
            if (page > 1) {
                throw e;
            }
        }
        if (page == 1) {
            return fetchDdNewsRssFallback();
        }
        return new ArrayList<>();
    }

    private List<NewsArticle> fetchDdNewsRssFallback() throws IOException {
        List<NewsArticle> articles = new ArrayList<>();
        String xml = executeGet(DD_NEWS_RSS_FALLBACK);
        if (xml == null || xml.isEmpty()) {
            return articles;
        }
        Document doc = Jsoup.parse(xml, "", Parser.xmlParser());
        for (Element item : doc.select("item")) {
            String title = item.select("title").text().trim();
            if (title.endsWith(" - DD News")) {
                title = title.substring(0, title.length() - " - DD News".length()).trim();
            }
            String link = item.select("link").text().trim();
            if (!title.isEmpty() && !link.isEmpty()) {
                articles.add(new NewsArticle(title, link, "", "", "DD News"));
            }
        }
        return articles;
    }

    private List<NewsArticle> fetchDdNews(int page) throws IOException {
        List<NewsArticle> articles = new ArrayList<>();
        String url = page <= 1 ? DD_NEWS_HOME : String.format(DD_NEWS_PAGE, page);
        String html = executeGet(url);
        if (html == null || html.isEmpty()) {
            return articles;
        }
        Document doc = Jsoup.parse(html);
        Elements blocks = doc.select("article, div.card, div.post-item");
        for (Element block : blocks) {
            Element linkEl = block.selectFirst("a[href]");
            if (linkEl == null) {
                continue;
            }
            String title = linkEl.text().trim();
            if (title.isEmpty()) {
                Element heading = block.selectFirst("h1, h2, h3, h4, .title");
                title = heading != null ? heading.text().trim() : "";
            }
            String link = linkEl.absUrl("href");
            if (link.isEmpty()) {
                link = linkEl.attr("href");
            }
            if (title.isEmpty() || link.isEmpty()) {
                continue;
            }
            Element descEl = block.selectFirst("p.blogDisc, p");
            String description = descEl != null ? descEl.text().trim() : "";
            Element imgEl = block.selectFirst("img");
            String imageUrl = imgEl != null ? imgEl.attr("src") : "";
            articles.add(new NewsArticle(title, link, description, imageUrl, "DD News"));
        }
        return articles;
    }

    private List<NewsArticle> fetchBbcRss() throws IOException {
        List<NewsArticle> articles = new ArrayList<>();
        String xml = executeGet(BBC_RSS_URL);
        if (xml == null || xml.isEmpty()) {
            return articles;
        }
        Document doc = Jsoup.parse(xml, "", Parser.xmlParser());
        for (Element item : doc.select("item")) {
            String title = item.select("title").text().trim();
            String link = item.select("link").text().trim();
            String description = item.select("description").text().trim();
            Element thumb = item.selectFirst("media|thumbnail, thumbnail");
            String imageUrl = thumb != null ? thumb.attr("url") : "";
            if (!title.isEmpty() && !link.isEmpty()) {
                articles.add(new NewsArticle(title, link, description, imageUrl, "BBC News"));
            }
        }
        return articles;
    }

    private String executeGet(String url) throws IOException {
        Request request = new Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0")
                .get()
                .build();
        Call call = newsHttpClient.newCall(request);
        activeCall = call;
        try (Response response = call.execute();
             ResponseBody body = response.body()) {
            if (!response.isSuccessful() || body == null) {
                return null;
            }
            return body.string();
        }
    }

    private CachedPayload readCache() {
        File cacheFile = new File(appContext.getCacheDir(), CACHE_FILE_NAME);
        if (!cacheFile.exists()) {
            return null;
        }
        try (FileReader reader = new FileReader(cacheFile)) {
            Type type = new TypeToken<CachedPayload>() {}.getType();
            return gson.fromJson(reader, type);
        } catch (Exception e) {
            return null;
        }
    }

    private void writeCache(List<NewsArticle> articles, boolean hasMore, String sourcesKey) {
        File cacheFile = new File(appContext.getCacheDir(), CACHE_FILE_NAME);
        CachedPayload payload = new CachedPayload();
        payload.timestamp = System.currentTimeMillis();
        payload.hasMore = hasMore;
        payload.sourcesKey = sourcesKey;
        payload.articles = articles;
        try (FileWriter writer = new FileWriter(cacheFile)) {
            gson.toJson(payload, writer);
        } catch (IOException ignored) {
        }
    }

    public void shutdown() {
        if (activeCall != null) {
            activeCall.cancel();
        }
        executorService.shutdown();
        fetchPool.shutdownNow();
    }
}
