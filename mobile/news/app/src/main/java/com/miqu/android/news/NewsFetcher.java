package com.miqu.android.news;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.miqu.android.news.HttpClientProvider;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.parser.Parser;

import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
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

    public interface BriefingCallback {
        void onBriefingReady(List<NewsArticle> articles, String sourceLabel, boolean includeSummary);
        void onError(String message);
    }

    private static final String SETTINGS_PREFS_NAME = "SettingsPrefs";
    public static final String KEY_BRIEFING_SOURCE_ID = "news_briefing_source_id";
    public static final String KEY_BRIEFING_COUNT = "news_briefing_count";
    public static final String KEY_BRIEFING_INCLUDE_SUMMARY = "news_briefing_include_summary";
    public static final String BRIEFING_SOURCE_ALL = "all";
    public static final int DEFAULT_BRIEFING_COUNT = 5;
    public static final boolean DEFAULT_BRIEFING_INCLUDE_SUMMARY = false;
    public static final String KEY_SOURCE_DD_NEWS = "news_source_dd_news";
    public static final String KEY_SOURCE_BBC_NEWS = "news_source_bbc_news";
    public static final String KEY_SOURCE_AL_JAZEERA = "news_source_al_jazeera";
    public static final String KEY_SOURCE_THE_HINDU = "news_source_the_hindu";
    public static final String KEY_SOURCE_INDIAN_EXPRESS = "news_source_indian_express";
    public static final String KEY_SOURCE_TIMES_OF_INDIA = "news_source_times_of_india";
    public static final String KEY_SOURCE_NPR_NEWS = "news_source_npr_news";
    public static final String KEY_SOURCE_NYTIMES = "news_source_nytimes";
    public static final String KEY_SOURCE_CBS_NEWS = "news_source_cbs_news";
    public static final String KEY_SOURCE_ABC_NEWS = "news_source_abc_news";
    public static final String KEY_SOURCE_SKY_NEWS = "news_source_sky_news";
    public static final String KEY_SOURCE_CBC_NEWS = "news_source_cbc_news";
    public static final String KEY_SOURCE_GLOBAL_NEWS = "news_source_global_news";
    public static final String KEY_SOURCE_ABC_AU = "news_source_abc_au";
    public static final String KEY_SOURCE_SMH = "news_source_smh";
    public static final String KEY_SOURCE_RNZ = "news_source_rnz";
    public static final String KEY_SOURCE_RTE = "news_source_rte";
    public static final String KEY_SOURCE_DW_NEWS = "news_source_dw_news";
    public static final String KEY_SOURCE_FRANCE24 = "news_source_france24";
    public static final String KEY_SOURCE_NHK = "news_source_nhk";
    public static final String KEY_SOURCE_JAPAN_TIMES = "news_source_japan_times";
    public static final String KEY_SOURCE_YONHAP = "news_source_yonhap";
    public static final String KEY_SOURCE_SCMP = "news_source_scmp";
    public static final String KEY_SOURCE_CNA = "news_source_cna";
    public static final String KEY_SOURCE_STRAITS_TIMES = "news_source_straits_times";
    public static final String KEY_SOURCE_ARAB_NEWS = "news_source_arab_news";
    public static final String KEY_SOURCE_DAILY_MAVERICK = "news_source_daily_maverick";
    public static final String KEY_SOURCE_PUNCH_NG = "news_source_punch_ng";
    public static final String KEY_SOURCE_BA_TIMES = "news_source_ba_times";

    private static final String DD_NEWS_RSS_URL = "https://ddnews.gov.in/en/category/top-stories/feed/";
    private static final String DD_NEWS_RSS_PAGE_URL = "https://ddnews.gov.in/en/category/top-stories/feed/?paged=%d";
    private static final String DD_NEWS_RSS_FALLBACK =
            "https://news.google.com/rss/search?q=site:ddnews.gov.in+when:7d&hl=en-IN&gl=IN&ceid=IN:en";
    private static final String CACHE_FILE_NAME = "news_articles_cache.json";
    private static final long CACHE_TTL_MS = 15 * 60 * 1000L; // 15 minutes

    /** Descriptor for a configurable news source in both fetching and News settings. */
    public static final class NewsSource {
        public final String prefKey;
        public final String id;
        public final String label;
        public final String summary;
        public final String group;
        final String url;
        public final boolean defaultEnabled;
        final boolean isDdNews;

        NewsSource(
                String prefKey,
                String id,
                String label,
                String summary,
                String group,
                String url,
                boolean defaultEnabled,
                boolean isDdNews) {
            this.prefKey = prefKey;
            this.id = id;
            this.label = label;
            this.summary = summary;
            this.group = group;
            this.url = url;
            this.defaultEnabled = defaultEnabled;
            this.isDdNews = isDdNews;
        }
    }

    public static final NewsSource[] ALL_SOURCES = {
            // International
            new NewsSource(KEY_SOURCE_BBC_NEWS, "bbc", "BBC News", "World headlines RSS from bbc.co.uk", "International", "https://feeds.bbci.co.uk/news/rss.xml", true, false),
            new NewsSource(KEY_SOURCE_AL_JAZEERA, "aj", "Al Jazeera", "World news RSS from aljazeera.com", "International", "https://www.aljazeera.com/xml/rss/all.xml", true, false),
            // India
            new NewsSource(KEY_SOURCE_DD_NEWS, "dd", "DD News", "Top stories RSS from ddnews.gov.in", "India", DD_NEWS_RSS_URL, true, true),
            new NewsSource(KEY_SOURCE_THE_HINDU, "hindu", "The Hindu", "India & world headlines RSS from thehindu.com", "India", "https://www.thehindu.com/feeder/default.rss", true, false),
            new NewsSource(KEY_SOURCE_INDIAN_EXPRESS, "ie", "The Indian Express", "Top stories RSS from indianexpress.com", "India", "https://indianexpress.com/feed/", true, false),
            new NewsSource(KEY_SOURCE_TIMES_OF_INDIA, "toi", "The Times of India", "Top stories RSS from timesofindia.indiatimes.com", "India", "https://timesofindia.indiatimes.com/rssfeedstopstories.cms", false, false),
            // United States
            new NewsSource(KEY_SOURCE_NPR_NEWS, "npr", "NPR News", "News headlines RSS from npr.org", "United States", "https://feeds.npr.org/1001/rss.xml", true, false),
            new NewsSource(KEY_SOURCE_NYTIMES, "nyt", "The New York Times", "Top stories RSS from nytimes.com", "United States", "https://rss.nytimes.com/services/xml/rss/nyt/HomePage.xml", false, false),
            new NewsSource(KEY_SOURCE_CBS_NEWS, "cbs", "CBS News", "Top stories RSS from cbsnews.com", "United States", "https://www.cbsnews.com/latest/rss/main", false, false),
            new NewsSource(KEY_SOURCE_ABC_NEWS, "abcus", "ABC News", "Top stories RSS from abcnews.go.com", "United States", "https://abcnews.go.com/abcnews/topstories", false, false),
            // United Kingdom
            new NewsSource(KEY_SOURCE_SKY_NEWS, "sky", "Sky News", "World headlines RSS from news.sky.com", "United Kingdom", "https://feeds.skynews.com/feeds/rss/world.xml", false, false),
            // Canada
            new NewsSource(KEY_SOURCE_CBC_NEWS, "cbc", "CBC News", "Top stories RSS from cbc.ca", "Canada", "https://www.cbc.ca/webfeed/rss/rss-topstories", false, false),
            new NewsSource(KEY_SOURCE_GLOBAL_NEWS, "globalca", "Global News", "National & world RSS from globalnews.ca", "Canada", "https://globalnews.ca/feed/", false, false),
            // Australia
            new NewsSource(KEY_SOURCE_ABC_AU, "abcau", "ABC News Australia", "Top stories RSS from abc.net.au", "Australia", "https://www.abc.net.au/news/feed/2942460/rss.xml", false, false),
            new NewsSource(KEY_SOURCE_SMH, "smh", "The Sydney Morning Herald", "Headlines RSS from smh.com.au", "Australia", "https://www.smh.com.au/rss/feed.xml", false, false),
            // New Zealand
            new NewsSource(KEY_SOURCE_RNZ, "rnz", "RNZ (Radio New Zealand)", "National news RSS from rnz.co.nz", "New Zealand", "https://www.rnz.co.nz/rss/national.xml", false, false),
            // Ireland
            new NewsSource(KEY_SOURCE_RTE, "rte", "RTÉ News", "News headlines RSS from rte.ie", "Ireland", "https://www.rte.ie/feeds/rss/?index=/news/", false, false),
            // Germany
            new NewsSource(KEY_SOURCE_DW_NEWS, "dw", "Deutsche Welle (DW)", "English world RSS from dw.com", "Germany", "https://rss.dw.com/rdf/rss-en-all", false, false),
            // France
            new NewsSource(KEY_SOURCE_FRANCE24, "f24", "France 24", "English world RSS from france24.com", "France", "https://www.france24.com/en/rss", false, false),
            // Japan
            new NewsSource(KEY_SOURCE_NHK, "nhk", "NHK News", "Top stories RSS from nhk.or.jp", "Japan", "https://www3.nhk.or.jp/rss/news/cat0.xml", false, false),
            new NewsSource(KEY_SOURCE_JAPAN_TIMES, "jt", "The Japan Times", "Japan & world RSS from japantimes.co.jp", "Japan", "https://www.japantimes.co.jp/feed/", false, false),
            // South Korea
            new NewsSource(KEY_SOURCE_YONHAP, "yna", "Yonhap News", "English headlines RSS from en.yna.co.kr", "South Korea", "https://en.yna.co.kr/RSS/news.xml", false, false),
            // China / Hong Kong
            new NewsSource(KEY_SOURCE_SCMP, "scmp", "South China Morning Post", "Asia & world RSS from scmp.com", "China / Hong Kong", "https://www.scmp.com/rss/91/feed", false, false),
            // Singapore
            new NewsSource(KEY_SOURCE_CNA, "cna", "CNA (Channel NewsAsia)", "Asia & world RSS from channelnewsasia.com", "Singapore", "https://www.channelnewsasia.com/api/v1/rss-outbound-feed?_format=xml", false, false),
            new NewsSource(KEY_SOURCE_STRAITS_TIMES, "st", "The Straits Times", "World news RSS from straitstimes.com", "Singapore", "https://www.straitstimes.com/news/world/rss.xml", false, false),
            // Saudi Arabia
            new NewsSource(KEY_SOURCE_ARAB_NEWS, "arabnews", "Arab News", "Middle East & world RSS from arabnews.com", "Saudi Arabia", "https://www.arabnews.com/rss.xml", false, false),
            // South Africa
            new NewsSource(KEY_SOURCE_DAILY_MAVERICK, "dm", "Daily Maverick", "South Africa news RSS from dailymaverick.co.za", "South Africa", "https://www.dailymaverick.co.za/dmrss/", false, false),
            // Nigeria
            new NewsSource(KEY_SOURCE_PUNCH_NG, "punch", "Punch Nigeria", "Nigeria headlines RSS from punchng.com", "Nigeria", "https://punchng.com/feed/", false, false),
            // Argentina
            new NewsSource(KEY_SOURCE_BA_TIMES, "batimes", "Buenos Aires Times", "English news RSS from batimes.com.ar", "Argentina", "https://www.batimes.com.ar/feed", false, false),
    };

    private final Context appContext;
    private final ExecutorService executorService = Executors.newSingleThreadExecutor();
    private final ExecutorService fetchPool = Executors.newFixedThreadPool(4);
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

    public static int getEnabledSourceCount(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(SETTINGS_PREFS_NAME, Context.MODE_PRIVATE);
        int count = 0;
        for (NewsSource source : ALL_SOURCES) {
            if (prefs.getBoolean(source.prefKey, source.defaultEnabled)) {
                count++;
            }
        }
        return count;
    }

    public static String getEnabledSourcesKey(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(SETTINGS_PREFS_NAME, Context.MODE_PRIVATE);
        StringBuilder sb = new StringBuilder();
        for (NewsSource source : ALL_SOURCES) {
            if (prefs.getBoolean(source.prefKey, source.defaultEnabled)) {
                if (sb.length() > 0) sb.append(',');
                sb.append(source.id);
            }
        }
        return sb.toString();
    }

    public static NewsSource findSourceById(String id) {
        if (id == null || id.isEmpty() || BRIEFING_SOURCE_ALL.equals(id)) {
            return null;
        }
        for (NewsSource source : ALL_SOURCES) {
            if (source.id.equals(id)) {
                return source;
            }
        }
        return null;
    }

    public static String getBriefingSourceId(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(SETTINGS_PREFS_NAME, Context.MODE_PRIVATE);
        String id = prefs.getString(KEY_BRIEFING_SOURCE_ID, BRIEFING_SOURCE_ALL);
        if (BRIEFING_SOURCE_ALL.equals(id) || findSourceById(id) != null) {
            return id;
        }
        return BRIEFING_SOURCE_ALL;
    }

    public static String getBriefingSourceLabel(Context context) {
        String id = getBriefingSourceId(context);
        NewsSource source = findSourceById(id);
        return source != null ? source.label : "All enabled sources";
    }

    public static int getBriefingCount(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(SETTINGS_PREFS_NAME, Context.MODE_PRIVATE);
        int count = prefs.getInt(KEY_BRIEFING_COUNT, DEFAULT_BRIEFING_COUNT);
        return Math.max(1, Math.min(20, count));
    }

    public static boolean isBriefingIncludeSummary(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(SETTINGS_PREFS_NAME, Context.MODE_PRIVATE);
        return prefs.getBoolean(KEY_BRIEFING_INCLUDE_SUMMARY, DEFAULT_BRIEFING_INCLUDE_SUMMARY);
    }

    public void fetchBriefingAsync(BriefingCallback callback) {
        final String sourceId = getBriefingSourceId(appContext);
        final int maxCount = getBriefingCount(appContext);
        final boolean includeSummary = isBriefingIncludeSummary(appContext);
        final NewsSource singleSource = findSourceById(sourceId);

        if (singleSource != null) {
            executorService.execute(() -> {
                try {
                    List<NewsArticle> result = singleSource.isDdNews
                            ? fetchDdNewsWithFallback(1)
                            : fetchRssFeed(singleSource.url, singleSource.label);
                    if (result == null || result.isEmpty()) {
                        mainHandler.post(() -> {
                            if (callback != null) {
                                callback.onError("No headlines available from " + singleSource.label + " right now.");
                            }
                        });
                        return;
                    }
                    List<NewsArticle> trimmed = result.size() > maxCount
                            ? new ArrayList<>(result.subList(0, maxCount))
                            : result;
                    mainHandler.post(() -> {
                        if (callback != null) {
                            callback.onBriefingReady(trimmed, singleSource.label, includeSummary);
                        }
                    });
                } catch (IOException e) {
                    mainHandler.post(() -> {
                        if (callback != null) {
                            callback.onError("Could not fetch headlines from " + singleSource.label + ".");
                        }
                    });
                }
            });
            return;
        }

        fetchNewsAsync(1, false, new NewsFetchCallback() {
            @Override
            public void onNewsFetched(List<NewsArticle> articles, boolean hasMore, boolean fromCache) {
                if (articles == null || articles.isEmpty()) {
                    if (callback != null) {
                        callback.onError("No news articles available right now. Check your enabled sources.");
                    }
                    return;
                }
                List<NewsArticle> trimmed = articles.size() > maxCount
                        ? new ArrayList<>(articles.subList(0, maxCount))
                        : articles;
                if (callback != null) {
                    callback.onBriefingReady(trimmed, "All enabled sources", includeSummary);
                }
            }

            @Override
            public void onError(String message) {
                if (callback != null) {
                    callback.onError(message != null && !message.isEmpty()
                            ? message
                            : "Could not load news briefing.");
                }
            }
        });
    }

    public void fetchNewsAsync(int page, boolean forceRefresh, NewsFetchCallback callback) {
        executorService.execute(() -> {
            SharedPreferences prefs = appContext.getSharedPreferences(SETTINGS_PREFS_NAME, Context.MODE_PRIVATE);
            boolean ddEnabled = prefs.getBoolean(KEY_SOURCE_DD_NEWS, true);
            String sourcesKey = getEnabledSourcesKey(appContext);

            if (sourcesKey.isEmpty()) {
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

                List<Future<List<NewsArticle>>> rssFutures = new ArrayList<>();
                if (page == 1) {
                    for (NewsSource source : ALL_SOURCES) {
                        if (!source.isDdNews && prefs.getBoolean(source.prefKey, source.defaultEnabled)) {
                            rssFutures.add(fetchPool.submit(() -> fetchRssFeed(source.url, source.label)));
                        }
                    }
                }

                List<List<NewsArticle>> perSourceLists = new ArrayList<>();
                List<NewsArticle> ddArticles = new ArrayList<>();
                Exception lastError = null;

                if (ddFuture != null) {
                    try {
                        List<NewsArticle> result = ddFuture.get();
                        if (result != null && !result.isEmpty()) {
                            ddArticles.addAll(result);
                            perSourceLists.add(ddArticles);
                        }
                    } catch (Exception e) {
                        lastError = e;
                    }
                }

                for (Future<List<NewsArticle>> future : rssFutures) {
                    try {
                        List<NewsArticle> result = future.get();
                        if (result != null && !result.isEmpty()) {
                            perSourceLists.add(result);
                        }
                    } catch (Exception e) {
                        lastError = e;
                    }
                }

                List<NewsArticle> combined = mergeArticles(perSourceLists);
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

    private List<NewsArticle> mergeArticles(List<List<NewsArticle>> perSourceLists) {
        int total = 0;
        int max = 0;
        for (List<NewsArticle> list : perSourceLists) {
            total += list.size();
            if (list.size() > max) {
                max = list.size();
            }
        }
        List<NewsArticle> merged = new ArrayList<>(total);
        for (int i = 0; i < max; i++) {
            for (List<NewsArticle> list : perSourceLists) {
                if (i < list.size()) {
                    merged.add(list.get(i));
                }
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
        String xml = executeGet(DD_NEWS_RSS_FALLBACK);
        return parseRssItems(xml, "DD News", true, false);
    }

    private List<NewsArticle> fetchDdNews(int page) throws IOException {
        String url = page <= 1
                ? DD_NEWS_RSS_URL
                : String.format(Locale.US, DD_NEWS_RSS_PAGE_URL, page);
        String xml = executeGet(url);
        return parseRssItems(xml, "DD News", false, true);
    }

    private List<NewsArticle> fetchRssFeed(String url, String sourceLabel) throws IOException {
        String xml = executeGet(url);
        return parseRssItems(xml, sourceLabel, false, true);
    }

    private List<NewsArticle> parseRssItems(
            String xml, String source, boolean stripDdSuffix, boolean includeDescription) {
        List<NewsArticle> articles = new ArrayList<>();
        if (xml == null || xml.isEmpty()) {
            return articles;
        }
        Document doc = Jsoup.parse(xml, "", Parser.xmlParser());
        for (Element item : doc.select("item")) {
            String title = item.select("title").text().trim();
            if (stripDdSuffix && title.endsWith(" - DD News")) {
                title = title.substring(0, title.length() - " - DD News".length()).trim();
            }
            String link = item.select("link").text().trim();
            if (title.isEmpty() || link.isEmpty()) {
                continue;
            }
            String description = "";
            if (includeDescription) {
                String rawDesc = item.select("description").text().trim();
                description = rawDesc.isEmpty() ? "" : Jsoup.parse(rawDesc).text().trim();
            }
            String imageUrl = extractImageUrl(item);
            articles.add(new NewsArticle(title, link, description, imageUrl, source));
        }
        return articles;
    }

    private String extractImageUrl(Element item) {
        Element thumb = item.selectFirst("media|thumbnail, thumbnail, media|content, content, enclosure[url]");
        if (thumb != null) {
            String url = thumb.attr("url");
            if (!url.isEmpty()) {
                return url;
            }
        }
        Element encoded = item.selectFirst("content|encoded");
        if (encoded != null) {
            Document frag = Jsoup.parseBodyFragment(encoded.text());
            for (Element img : frag.select("img[src]")) {
                String src = img.attr("src").trim();
                if (!src.isEmpty() && !src.contains("tracking") && !src.contains("pixel")) {
                    return src;
                }
            }
        }
        return "";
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
