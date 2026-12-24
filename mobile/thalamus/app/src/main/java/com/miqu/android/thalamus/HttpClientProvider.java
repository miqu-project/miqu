package com.miqu.android.thalamus;

import android.content.Context;

import java.io.File;
import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.TimeUnit;

import okhttp3.Cache;
import okhttp3.ConnectionSpec;
import okhttp3.OkHttpClient;

/**
 * Centralized provider for pooled, modern-TLS OkHttpClient instances across the app.
 */
public final class HttpClientProvider {

    private static final long HTTP_CACHE_SIZE_BYTES = 5L * 1024L * 1024L;

    private static volatile OkHttpClient modernClient;
    private static volatile OkHttpClient cachedClient;
    private static volatile OkHttpClient localClient;

    private HttpClientProvider() {
    }

    /**
     * Returns the shared HTTPS client enforcing modern TLS, connection pooling, and timeouts.
     */
    public static OkHttpClient getClient() {
        if (modernClient == null) {
            synchronized (HttpClientProvider.class) {
                if (modernClient == null) {
                    modernClient = baseBuilder().build();
                }
            }
        }
        return modernClient;
    }

    /**
     * Returns the shared HTTPS client backed by an on-disk HTTP cache.
     */
    public static OkHttpClient getCachedClient(Context context) {
        if (cachedClient == null) {
            synchronized (HttpClientProvider.class) {
                if (cachedClient == null) {
                    File cacheDir = new File(context.getApplicationContext().getCacheDir(), "http_cache");
                    cachedClient = baseBuilder()
                            .cache(new Cache(cacheDir, HTTP_CACHE_SIZE_BYTES))
                            .build();
                }
            }
        }
        return cachedClient;
    }

    /**
     * Returns a pooled OkHttpClient allowing local cleartext loopback traffic (e.g. local Ollama)
     * with extended streaming read timeout.
     */
    public static OkHttpClient getLocalClient() {
        if (localClient == null) {
            synchronized (HttpClientProvider.class) {
                if (localClient == null) {
                    localClient = new OkHttpClient.Builder()
                            .connectionSpecs(Arrays.asList(ConnectionSpec.MODERN_TLS, ConnectionSpec.CLEARTEXT))
                            .connectTimeout(15, TimeUnit.SECONDS)
                            .readTimeout(60, TimeUnit.SECONDS)
                            .followRedirects(true)
                            .followSslRedirects(true)
                            .build();
                }
            }
        }
        return localClient;
    }

    private static OkHttpClient.Builder baseBuilder() {
        return new OkHttpClient.Builder()
                .connectionSpecs(Collections.singletonList(ConnectionSpec.MODERN_TLS))
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .callTimeout(25, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true);
    }
}
