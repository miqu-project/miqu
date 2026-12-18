package com.anis.android.watch.nativeplayer;

import android.content.Context;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.OptIn;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.database.StandaloneDatabaseProvider;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.cache.CacheDataSink;
import androidx.media3.datasource.cache.CacheDataSource;
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor;
import androidx.media3.datasource.cache.SimpleCache;

import java.io.File;

/**
 * Bounded LRU disk cache for Media3 streams.
 * Strictly reactive: caches byte ranges only as playback reads them (no aggressive preloading),
 * eliminating duplicate CDN requests when seeking backward, rotating, or looping Shorts.
 */
@OptIn(markerClass = UnstableApi.class)
public final class StreamCacheManager {

    private static final String TAG = "StreamCacheManager";
    private static final long MAX_CACHE_BYTES = 150L * 1024L * 1024L; // 150 MB cap
    private static final long FRAGMENT_SIZE_BYTES = 2L * 1024L * 1024L;

    private static volatile SimpleCache sharedCache;

    private StreamCacheManager() {}

    public static SimpleCache getCache(@NonNull Context context) {
        if (sharedCache == null) {
            synchronized (StreamCacheManager.class) {
                if (sharedCache == null) {
                    try {
                        Context app = context.getApplicationContext();
                        File cacheDir = new File(app.getCacheDir(), "media3_stream_cache");
                        if (!cacheDir.exists()) {
                            //noinspection ResultOfMethodCallIgnored
                            cacheDir.mkdirs();
                        }
                        sharedCache = new SimpleCache(
                                cacheDir,
                                new LeastRecentlyUsedCacheEvictor(MAX_CACHE_BYTES),
                                new StandaloneDatabaseProvider(app)
                        );
                    } catch (Throwable t) {
                        Log.w(TAG, "SimpleCache init skipped: " + t.getMessage());
                        return null;
                    }
                }
            }
        }
        return sharedCache;
    }

    @NonNull
    public static DataSource.Factory wrapDataSourceFactory(
            @NonNull Context context,
            @NonNull DataSource.Factory upstreamFactory
    ) {
        SimpleCache cache = getCache(context);
        if (cache == null) {
            return upstreamFactory;
        }
        CacheDataSink.Factory sinkFactory = new CacheDataSink.Factory()
                .setCache(cache)
                .setFragmentSize(FRAGMENT_SIZE_BYTES);
        return new CacheDataSource.Factory()
                .setCache(cache)
                .setUpstreamDataSourceFactory(upstreamFactory)
                .setCacheWriteDataSinkFactory(sinkFactory)
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR);
    }

    public static long getUsedBytes(@NonNull Context context) {
        SimpleCache cache = getCache(context);
        return cache != null ? Math.max(0L, cache.getCacheSpace()) : 0L;
    }
}
