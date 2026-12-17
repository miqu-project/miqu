package com.anis.android.watch.nativeplayer;

import android.net.Uri;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.OptIn;
import androidx.media3.common.C;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.datasource.TransferListener;
import androidx.media3.datasource.okhttp.OkHttpDataSource;

import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;

/**
 * Media3 DataSource wrapper that converts unbounded progressive reads on googlevideo.com URLs
 * into bounded HTTP Range chunk requests. YouTube CDN nodes reject unbounded GETs (and oversized
 * byte ranges) with HTTP 403 on native mobile client streams, while returning HTTP 206 for bounded
 * sequential chunks.
 */
@OptIn(markerClass = UnstableApi.class)
public final class YoutubeRangeDataSource implements DataSource {

    private static final String TAG = "YoutubeRangeDataSource";
    private static final long CHUNK_SIZE_BYTES = 512L * 1024L; // 512 KB bounded chunks

    private static volatile OkHttpClient sharedMediaClient;

    private final OkHttpDataSource delegate;
    private final String clientLabel;

    private boolean chunkedMode = false;
    private DataSpec rootSpec;
    private long logicalStartPosition = 0L;
    private long logicalCurrentPosition = 0L;
    private long logicalRequestedLength = C.LENGTH_UNSET;
    private long totalResourceLength = C.LENGTH_UNSET;
    private long currentChunkRequestedBytes = 0L;
    private long currentChunkBytesRead = 0L;
    private boolean delegateOpened = false;

    public static OkHttpClient getSharedMediaClient() {
        if (sharedMediaClient == null) {
            synchronized (YoutubeRangeDataSource.class) {
                if (sharedMediaClient == null) {
                    // Intentionally omit web CookieJar so YouTube web cookies do not interfere with CDN requests
                    sharedMediaClient = new OkHttpClient.Builder()
                            .connectTimeout(15, TimeUnit.SECONDS)
                            .readTimeout(25, TimeUnit.SECONDS)
                            .writeTimeout(15, TimeUnit.SECONDS)
                            .followRedirects(true)
                            .followSslRedirects(true)
                            .retryOnConnectionFailure(true)
                            .build();
                }
            }
        }
        return sharedMediaClient;
    }

    public static final class Factory implements DataSource.Factory {
        private final OkHttpDataSource.Factory delegateFactory;
        private final String clientLabel;

        public Factory(
                @NonNull String clientLabel,
                @Nullable String userAgent,
                @Nullable Map<String, String> defaultHeaders
        ) {
            this.clientLabel = clientLabel;
            this.delegateFactory = new OkHttpDataSource.Factory(getSharedMediaClient());
            if (userAgent != null && !userAgent.isEmpty()) {
                this.delegateFactory.setUserAgent(userAgent);
            }
            if (defaultHeaders != null && !defaultHeaders.isEmpty()) {
                this.delegateFactory.setDefaultRequestProperties(defaultHeaders);
            }
        }

        @NonNull
        @Override
        public DataSource createDataSource() {
            return new YoutubeRangeDataSource((OkHttpDataSource) delegateFactory.createDataSource(), clientLabel);
        }
    }

    private YoutubeRangeDataSource(@NonNull OkHttpDataSource delegate, @NonNull String clientLabel) {
        this.delegate = delegate;
        this.clientLabel = clientLabel;
    }

    @Override
    public void addTransferListener(@NonNull TransferListener transferListener) {
        delegate.addTransferListener(transferListener);
    }

    @Override
    public long open(@NonNull DataSpec dataSpec) throws IOException {
        closeDelegateQuietly();
        this.rootSpec = dataSpec;
        this.logicalStartPosition = Math.max(0L, dataSpec.position);
        this.logicalCurrentPosition = this.logicalStartPosition;
        this.logicalRequestedLength = dataSpec.length;
        this.totalResourceLength = C.LENGTH_UNSET;
        this.currentChunkRequestedBytes = 0L;
        this.currentChunkBytesRead = 0L;

        Uri uri = dataSpec.uri;
        this.chunkedMode = shouldUseChunkedRange(uri, dataSpec);
        if (!chunkedMode) {
            try {
                long opened = delegate.open(dataSpec);
                delegateOpened = true;
                return opened;
            } catch (IOException e) {
                logOpenFailure(dataSpec, -1, e);
                throw e;
            }
        }

        long chunkBytesOpened = openNextChunk(true);
        if (chunkBytesOpened <= 0 && totalResourceLength == 0L) {
            return 0L;
        }

        if (logicalRequestedLength != C.LENGTH_UNSET) {
            if (totalResourceLength != C.LENGTH_UNSET) {
                return Math.max(0L, Math.min(logicalRequestedLength, totalResourceLength - logicalStartPosition));
            }
            return logicalRequestedLength;
        }
        if (totalResourceLength != C.LENGTH_UNSET) {
            return Math.max(0L, totalResourceLength - logicalStartPosition);
        }
        return C.LENGTH_UNSET;
    }

    private boolean shouldUseChunkedRange(@Nullable Uri uri, @NonNull DataSpec spec) {
        if (uri == null || spec.httpMethod != DataSpec.HTTP_METHOD_GET) {
            return false;
        }
        String host = uri.getHost() != null ? uri.getHost().toLowerCase(Locale.US) : "";
        String path = uri.getPath() != null ? uri.getPath().toLowerCase(Locale.US) : "";
        if (!host.contains("googlevideo.com")) {
            return false;
        }
        // HLS playlists, DASH manifests, and segment URLs handle their own framing
        if (path.endsWith(".m3u8") || path.endsWith(".mpd") || path.contains("/manifest/")) {
            return false;
        }
        return path.contains("videoplayback");
    }

    private long openNextChunk(boolean isInitialOpen) throws IOException {
        closeDelegateQuietly();

        long maxRemaining = CHUNK_SIZE_BYTES;
        if (logicalRequestedLength != C.LENGTH_UNSET) {
            long reqRemaining = (logicalStartPosition + logicalRequestedLength) - logicalCurrentPosition;
            if (reqRemaining <= 0L) {
                return 0L;
            }
            maxRemaining = Math.min(maxRemaining, reqRemaining);
        }
        if (totalResourceLength != C.LENGTH_UNSET) {
            long totalRemaining = totalResourceLength - logicalCurrentPosition;
            if (totalRemaining <= 0L) {
                return 0L;
            }
            maxRemaining = Math.min(maxRemaining, totalRemaining);
        }

        long chunkLength = Math.max(1L, maxRemaining);
        DataSpec chunkSpec = rootSpec.buildUpon()
                .setPosition(logicalCurrentPosition)
                .setLength(chunkLength)
                .build();

        this.currentChunkRequestedBytes = chunkLength;
        this.currentChunkBytesRead = 0L;

        try {
            long opened = delegate.open(chunkSpec);
            delegateOpened = true;
            updateTotalLengthFromHeaders();
            if (isInitialOpen) {
                Log.d(TAG, "Opened [" + clientLabel + "] itag=" + safeQueryParam(rootSpec.uri, "itag")
                        + " pos=" + logicalStartPosition
                        + " chunk=" + chunkLength
                        + " totalLen=" + totalResourceLength
                        + " host=" + safeHost(rootSpec.uri));
            }
            return opened;
        } catch (IOException e) {
            logOpenFailure(chunkSpec, chunkLength, e);
            throw e;
        }
    }

    private void updateTotalLengthFromHeaders() {
        Map<String, List<String>> headers = delegate.getResponseHeaders();
        if (headers == null || headers.isEmpty()) return;

        for (Map.Entry<String, List<String>> entry : headers.entrySet()) {
            String key = entry.getKey();
            if (key != null && key.equalsIgnoreCase("Content-Range")) {
                List<String> values = entry.getValue();
                if (values != null && !values.isEmpty()) {
                    String cr = values.get(0);
                    // Format: "bytes 0-524287/14863021"
                    int slash = cr.lastIndexOf('/');
                    if (slash >= 0 && slash + 1 < cr.length()) {
                        String totalStr = cr.substring(slash + 1).trim();
                        if (!"*".equals(totalStr)) {
                            try {
                                long parsed = Long.parseLong(totalStr);
                                if (parsed > 0L) {
                                    totalResourceLength = parsed;
                                }
                            } catch (NumberFormatException ignored) {
                            }
                        }
                    }
                }
                return;
            }
        }
    }

    @Override
    public int read(@NonNull byte[] buffer, int offset, int length) throws IOException {
        if (!chunkedMode) {
            return delegate.read(buffer, offset, length);
        }
        if (length == 0) {
            return 0;
        }

        while (true) {
            if (!delegateOpened) {
                long opened = openNextChunk(false);
                if (opened <= 0L) {
                    return C.RESULT_END_OF_INPUT;
                }
            }

            int read = delegate.read(buffer, offset, length);
            if (read > 0) {
                logicalCurrentPosition += read;
                currentChunkBytesRead += read;
                return read;
            }

            // read == C.RESULT_END_OF_INPUT
            closeDelegateQuietly();
            if (hasMoreBytesToRead()) {
                long opened = openNextChunk(false);
                if (opened <= 0L) {
                    return C.RESULT_END_OF_INPUT;
                }
                continue;
            }
            return C.RESULT_END_OF_INPUT;
        }
    }

    private boolean hasMoreBytesToRead() {
        if (logicalRequestedLength != C.LENGTH_UNSET) {
            if (logicalCurrentPosition >= logicalStartPosition + logicalRequestedLength) {
                return false;
            }
        }
        if (totalResourceLength != C.LENGTH_UNSET) {
            return logicalCurrentPosition < totalResourceLength;
        }
        // Without a known total length, continue only if the previous chunk actually delivered full bytes
        return currentChunkRequestedBytes > 0L && currentChunkBytesRead >= currentChunkRequestedBytes;
    }

    @Nullable
    @Override
    public Uri getUri() {
        Uri u = delegate.getUri();
        return u != null ? u : (rootSpec != null ? rootSpec.uri : null);
    }

    @NonNull
    @Override
    public Map<String, List<String>> getResponseHeaders() {
        Map<String, List<String>> h = delegate.getResponseHeaders();
        return h != null ? h : Collections.emptyMap();
    }

    @Override
    public void close() throws IOException {
        rootSpec = null;
        chunkedMode = false;
        closeDelegateQuietly();
    }

    private void closeDelegateQuietly() {
        if (delegateOpened) {
            delegateOpened = false;
            try {
                delegate.close();
            } catch (Exception ignored) {
            }
        }
    }

    private void logOpenFailure(DataSpec spec, long chunkLen, IOException e) {
        String codeInfo = "";
        if (e instanceof HttpDataSource.InvalidResponseCodeException) {
            HttpDataSource.InvalidResponseCodeException ire = (HttpDataSource.InvalidResponseCodeException) e;
            codeInfo = " httpCode=" + ire.responseCode + " headers=" + ire.headerFields;
        }
        Log.e(TAG, "Stream open FAILED [" + clientLabel + "] itag=" + safeQueryParam(spec.uri, "itag")
                + " pos=" + spec.position
                + " len=" + spec.length
                + " chunkReq=" + chunkLen
                + " host=" + safeHost(spec.uri)
                + codeInfo
                + " err=" + e.getMessage());
    }

    private static String safeHost(@Nullable Uri uri) {
        return uri != null && uri.getHost() != null ? uri.getHost() : "";
    }

    private static String safeQueryParam(@Nullable Uri uri, @NonNull String key) {
        if (uri == null) return "";
        try {
            String v = uri.getQueryParameter(key);
            return v != null ? v : "";
        } catch (Exception ignored) {
            return "";
        }
    }
}
