package com.anis.android.watch.offline;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.anis.android.watch.nativeplayer.PlayerStreamFetcher;
import com.anis.android.watch.nativeplayer.StreamFormat;
import com.anis.android.watch.nativeplayer.StreamingManifest;
import com.anis.android.watch.scrappers.commonUtils.ScrapperHttpClient;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Manages app-private offline downloads using the Nerdy pipe (PlayerStreamFetcher)
 * stored under filesDir/offline_media (never cacheDir LRU).
 * Downloads run sequentially (one video at a time) to avoid rate-limit spikes.
 */
public class OfflineManager {

    private static final String TAG = "OfflineManager";
    private static final String PREF_NAME = "watch_offline_prefs";
    private static final String KEY_ITEMS = "offline_items_json";
    public static final String KEY_SKIP_NERDY_WARNING = "skip_nerdy_offline_warning";

    private static final long CHUNK_BYTES = 2L * 1024L * 1024L; // 2 MB range chunks
    private static volatile OfflineManager instance;

    public interface Listener {
        void onOfflineListChanged();
    }

    public interface ExportCallback {
        void onSuccess(String displayPath);
        void onError(String message);
    }

    private final Context appContext;
    private final SharedPreferences prefs;
    private final ExecutorService downloadExecutor = Executors.newSingleThreadExecutor();
    private final ExecutorService exportExecutor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final java.util.concurrent.ConcurrentHashMap<String, Long> activeTaskGenerations = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.concurrent.atomic.AtomicLong taskGenCounter = new java.util.concurrent.atomic.AtomicLong(0L);
    private final ThreadLocal<Long> currentTaskGeneration = new ThreadLocal<>();
    private final List<Listener> listeners = new ArrayList<>();
    private final OkHttpClient httpClient;

    private OfflineManager(@NonNull Context context) {
        this.appContext = context.getApplicationContext();
        this.prefs = appContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        this.httpClient = new OkHttpClient.Builder()
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(45, TimeUnit.SECONDS)
                .followRedirects(true)
                .build();
        recoverInterruptedItems();
    }

    public static OfflineManager getInstance(@NonNull Context context) {
        if (instance == null) {
            synchronized (OfflineManager.class) {
                if (instance == null) {
                    instance = new OfflineManager(context);
                }
            }
        }
        return instance;
    }

    public boolean shouldSkipNerdyWarning() {
        return prefs.getBoolean(KEY_SKIP_NERDY_WARNING, false);
    }

    public void setSkipNerdyWarning(boolean skip) {
        prefs.edit().putBoolean(KEY_SKIP_NERDY_WARNING, skip).apply();
    }

    public void addListener(@NonNull Listener listener) {
        synchronized (listeners) {
            if (!listeners.contains(listener)) listeners.add(listener);
        }
    }

    public void removeListener(@NonNull Listener listener) {
        synchronized (listeners) {
            listeners.remove(listener);
        }
    }

    private void notifyListeners() {
        List<Listener> snapshot;
        synchronized (listeners) {
            snapshot = new ArrayList<>(listeners);
        }
        mainHandler.post(() -> {
            for (Listener l : snapshot) {
                l.onOfflineListChanged();
            }
        });
    }

    private synchronized void recoverInterruptedItems() {
        List<OfflineItem> items = getItems();
        boolean changed = false;
        for (OfflineItem item : items) {
            if (OfflineItem.STATUS_QUEUED.equals(item.status)
                    || OfflineItem.STATUS_FETCHING.equals(item.status)
                    || OfflineItem.STATUS_DOWNLOADING.equals(item.status)) {
                item.status = OfflineItem.STATUS_FAILED;
                item.errorMessage = "Interrupted — tap Retry";
                changed = true;
            }
        }
        if (changed) saveItems(items);
    }

    @NonNull
    public synchronized List<OfflineItem> getItems() {
        List<OfflineItem> result = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(prefs.getString(KEY_ITEMS, "[]"));
            for (int i = 0; i < array.length(); i++) {
                JSONObject obj = array.optJSONObject(i);
                if (obj != null) result.add(OfflineItem.fromJson(obj));
            }
        } catch (JSONException ignored) {
        }
        return result;
    }

    @Nullable
    public synchronized OfflineItem getItem(@NonNull String videoId) {
        for (OfflineItem item : getItems()) {
            if (videoId.equals(item.videoId)) return item;
        }
        return null;
    }

    private synchronized void saveItems(@NonNull List<OfflineItem> items) {
        JSONArray array = new JSONArray();
        for (OfflineItem item : items) {
            try {
                array.put(item.toJson());
            } catch (JSONException ignored) {
            }
        }
        prefs.edit().putString(KEY_ITEMS, array.toString()).apply();
    }

    private synchronized void upsertItem(@NonNull OfflineItem updated) {
        List<OfflineItem> items = getItems();
        List<OfflineItem> next = new ArrayList<>();
        boolean replaced = false;
        for (OfflineItem existing : items) {
            if (updated.videoId.equals(existing.videoId)) {
                next.add(updated);
                replaced = true;
            } else {
                next.add(existing);
            }
        }
        if (!replaced) {
            next.add(0, updated);
        }
        saveItems(next);
        notifyListeners();
    }

    public void enqueueDownload(
            @NonNull String videoId,
            @Nullable String title,
            @Nullable String channelName,
            @Nullable String duration,
            @Nullable String thumbnailUrl,
            @NonNull String preferredQuality,
            boolean audioOnly,
            @Nullable String apiKey,
            @Nullable JSONObject sessionContext
    ) {
        if (videoId.isEmpty()) return;

        long taskGen = taskGenCounter.incrementAndGet();
        activeTaskGenerations.put(videoId, taskGen);

        OfflineItem item = new OfflineItem();
        item.videoId = videoId;
        item.title = title != null && !title.isEmpty() ? title : videoId;
        item.channelName = channelName != null ? channelName : "";
        item.duration = duration != null ? duration : "";
        item.thumbnailUrl = thumbnailUrl != null ? thumbnailUrl : "";
        item.isAudioOnly = audioOnly;
        item.preferredQuality = preferredQuality;
        item.qualityLabel = audioOnly ? "Audio only" : preferredQuality;
        item.status = OfflineItem.STATUS_QUEUED;
        item.errorMessage = "";
        item.downloadedBytes = 0L;
        item.totalBytes = 0L;
        item.createdAt = System.currentTimeMillis();
        upsertItem(item);

        String resolvedApiKey = apiKey != null ? apiKey : "";
        JSONObject resolvedContext = sessionContext;

        downloadExecutor.execute(() -> {
            currentTaskGeneration.set(taskGen);
            try {
                runDownload(item, resolvedApiKey, resolvedContext);
            } finally {
                currentTaskGeneration.remove();
            }
        });
    }

    public void cancel(@NonNull String videoId) {
        activeTaskGenerations.remove(videoId);
        OfflineItem item = getItem(videoId);
        if (item != null && !OfflineItem.STATUS_COMPLETED.equals(item.status)) {
            item.status = OfflineItem.STATUS_CANCELLED;
            item.errorMessage = "Cancelled";
            upsertItem(item);
        }
    }

    public void delete(@NonNull String videoId) {
        cancel(videoId);
        File dir = getVideoDir(videoId);
        deleteRecursive(dir);
        synchronized (this) {
            List<OfflineItem> items = getItems();
            List<OfflineItem> next = new ArrayList<>();
            for (OfflineItem i : items) {
                if (!videoId.equals(i.videoId)) next.add(i);
            }
            saveItems(next);
        }
        notifyListeners();
    }

    private boolean isCancelled(@NonNull String videoId) {
        Long myGen = currentTaskGeneration.get();
        Long activeGen = activeTaskGenerations.get(videoId);
        return myGen == null || activeGen == null || !myGen.equals(activeGen);
    }

    private File getVideoDir(@NonNull String videoId) {
        File base = new File(appContext.getFilesDir(), "offline_media");
        File dir = new File(base, videoId);
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    private void runDownload(@NonNull OfflineItem item, String apiKey, JSONObject sessionContext) {
        if (isCancelled(item.videoId)) return;

        if (apiKey == null || apiKey.isEmpty()) {
            item.status = OfflineItem.STATUS_FAILED;
            item.errorMessage = "Feed not loaded yet — open Home first, then retry.";
            upsertItem(item);
            return;
        }

        item.status = OfflineItem.STATUS_FETCHING;
        item.errorMessage = "";
        upsertItem(item);

        // Fetch stream URLs via the existing Nerdy pipe fetcher.
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<PlayerStreamFetcher.StreamFetchResult> resultRef = new AtomicReference<>();
        AtomicReference<Exception> errorRef = new AtomicReference<>();

        PlayerStreamFetcher.fetchStreams(appContext, apiKey, sessionContext, item.videoId,
                new PlayerStreamFetcher.StreamFetchCallback() {
                    @Override
                    public void onSuccess(PlayerStreamFetcher.StreamFetchResult result) {
                        resultRef.set(result);
                        latch.countDown();
                    }

                    @Override
                    public void onError(Exception error) {
                        errorRef.set(error);
                        latch.countDown();
                    }
                });

        try {
            if (!latch.await(90, TimeUnit.SECONDS)) {
                item.status = OfflineItem.STATUS_FAILED;
                item.errorMessage = "Timed out fetching streams.";
                upsertItem(item);
                return;
            }
        } catch (InterruptedException e) {
            item.status = OfflineItem.STATUS_CANCELLED;
            upsertItem(item);
            return;
        }

        if (isCancelled(item.videoId)) return;

        PlayerStreamFetcher.StreamFetchResult fetchResult = resultRef.get();
        if (fetchResult == null || fetchResult.manifest == null) {
            Exception err = errorRef.get();
            item.status = OfflineItem.STATUS_FAILED;
            item.errorMessage = err != null && err.getMessage() != null ? err.getMessage() : "Could not fetch streams.";
            upsertItem(item);
            return;
        }

        StreamingManifest manifest = fetchResult.manifest;
        if (!manifest.hasDirectPlayableStreams() && manifest.hasManifestStreams()) {
            item.status = OfflineItem.STATUS_FAILED;
            item.errorMessage = "Only HLS/DASH stream available (cannot save offline yet).";
            upsertItem(item);
            return;
        }
        String ua = (fetchResult.userAgent != null && !fetchResult.userAgent.isEmpty())
                ? fetchResult.userAgent
                : "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36";
        String origin = fetchResult.httpHeaders != null && fetchResult.httpHeaders.get("Origin") != null
                ? fetchResult.httpHeaders.get("Origin")
                : "https://www.youtube.com";

        StreamFormat videoFmt = null;
        StreamFormat audioFmt = null;

        if (item.isAudioOnly) {
            audioFmt = pickBestAudio(manifest);
            if (audioFmt == null && !manifest.muxedFormats.isEmpty()) {
                // WEBVIEW_DIRECT fallback returns a single muxed stream (no separate audioFormats).
                audioFmt = pickBestMuxed(manifest, "360p");
            }
            if (audioFmt == null) {
                item.status = OfflineItem.STATUS_FAILED;
                item.errorMessage = "No audio stream available.";
                upsertItem(item);
                return;
            }
            String codecLabel = audioFmt.codecFamily.isEmpty()
                    ? audioFmt.container.toUpperCase(Locale.US)
                    : audioFmt.codecFamily;
            item.qualityLabel = audioFmt.isMuxed()
                    ? "Audio (muxed " + audioFmt.getResolutionKey() + ")"
                    : "Audio • " + codecLabel;
        } else {
            // Prefer MP4/H.264 adaptive pair when available so later Export to MP4 can mux cleanly.
            videoFmt = pickBestVideo(manifest, item.preferredQuality);
            audioFmt = pickBestAudioForVideo(manifest, videoFmt);
            if (videoFmt == null && !manifest.muxedFormats.isEmpty()) {
                videoFmt = pickBestMuxed(manifest, item.preferredQuality);
                audioFmt = null;
            }
            if (videoFmt == null) {
                item.status = OfflineItem.STATUS_FAILED;
                item.errorMessage = "No video stream available.";
                upsertItem(item);
                return;
            }
            item.qualityLabel = videoFmt.getResolutionKey()
                    + (videoFmt.codecFamily.isEmpty() ? "" : " • " + videoFmt.codecFamily);
        }

        File dir = getVideoDir(item.videoId);
        // Remove any previous video/audio files so replacing a download doesn't leave orphaned media.
        File[] existingFiles = dir.listFiles();
        if (existingFiles != null) {
            for (File f : existingFiles) {
                String n = f.getName();
                if (n.startsWith("video.") || n.startsWith("audio.")) {
                    f.delete();
                }
            }
        }
        // Save thumbnail locally for fully offline browsing.
        if (!item.thumbnailUrl.isEmpty()) {
            File thumbFile = new File(dir, "thumb.jpg");
            if (downloadSmallFile(item.thumbnailUrl, thumbFile)) {
                item.localThumbnailPath = thumbFile.getAbsolutePath();
            }
        }

        long expectedTotal = (videoFmt != null ? Math.max(0L, videoFmt.contentLength) : 0L)
                + (audioFmt != null ? Math.max(0L, audioFmt.contentLength) : 0L);
        item.totalBytes = expectedTotal;
        item.downloadedBytes = 0L;
        item.status = OfflineItem.STATUS_DOWNLOADING;
        upsertItem(item);

        try {
            long cumulative = 0L;
            if (videoFmt != null) {
                String ext = safeExt(videoFmt.container, "mp4");
                File outVideo = new File(dir, "video." + ext);
                cumulative = downloadStreamChunked(item, videoFmt.url, outVideo, ua, origin, videoFmt.contentLength, cumulative);
                item.videoFilePath = outVideo.getAbsolutePath();
                item.videoMime = videoFmt.mimeType;
                item.videoContainer = ext;
            }
            if (isCancelled(item.videoId)) return;

            if (audioFmt != null) {
                String ext = safeExt(audioFmt.container, "m4a");
                File outAudio = new File(dir, "audio." + ext);
                cumulative = downloadStreamChunked(item, audioFmt.url, outAudio, ua, origin, audioFmt.contentLength, cumulative);
                item.audioFilePath = outAudio.getAbsolutePath();
                item.audioMime = audioFmt.mimeType;
                item.audioContainer = ext;
            }
            if (isCancelled(item.videoId)) return;

            item.downloadedBytes = cumulative;
            item.totalBytes = Math.max(item.totalBytes, cumulative);
            item.status = OfflineItem.STATUS_COMPLETED;
            item.errorMessage = "";
            upsertItem(item);
        } catch (Exception e) {
            if (isCancelled(item.videoId)) return;
            Log.e(TAG, "Download failed for " + item.videoId, e);
            item.status = OfflineItem.STATUS_FAILED;
            item.errorMessage = e.getMessage() != null ? e.getMessage() : "Download failed";
            upsertItem(item);
        }
    }

    private long downloadStreamChunked(
            @NonNull OfflineItem item,
            @NonNull String url,
            @NonNull File targetFile,
            @NonNull String userAgent,
            @NonNull String origin,
            long knownLength,
            long baseOffset
    ) throws IOException {
        File partFile = new File(targetFile.getParentFile(), targetFile.getName() + ".part");
        if (partFile.exists()) partFile.delete();

        long downloaded = 0L;
        long total = knownLength > 0 ? knownLength : -1L;
        long lastNotifyMs = 0L;

        try (FileOutputStream fos = new FileOutputStream(partFile)) {
            byte[] buf = new byte[32 * 1024];

            while (total < 0 || downloaded < total) {
                if (isCancelled(item.videoId)) {
                    throw new IOException("Cancelled");
                }

                long start = downloaded;
                long end = (total > 0) ? Math.min(total - 1, start + CHUNK_BYTES - 1) : (start + CHUNK_BYTES - 1);

                Request.Builder rb = new Request.Builder()
                        .url(url)
                        .header("User-Agent", userAgent)
                        .header("Range", "bytes=" + start + "-" + end);
                if (!origin.isEmpty()) {
                    rb.header("Origin", origin);
                    rb.header("Referer", origin + "/");
                }

                try (Response resp = httpClient.newCall(rb.build()).execute()) {
                    if (resp.code() == 416 && downloaded > 0) {
                        // Already reached EOF.
                        break;
                    }
                    if (!resp.isSuccessful() && resp.code() != 206) {
                        throw new IOException("HTTP " + resp.code());
                    }
                    ResponseBody body = resp.body();
                    if (body == null) throw new IOException("Empty response");

                    if (total < 0) {
                        String cr = resp.header("Content-Range");
                        if (cr != null && cr.contains("/")) {
                            String totStr = cr.substring(cr.lastIndexOf('/') + 1).trim();
                            try {
                                total = Long.parseLong(totStr);
                                item.totalBytes = Math.max(item.totalBytes, baseOffset + total);
                            } catch (NumberFormatException ignored) {
                            }
                        } else if (body.contentLength() > 0 && resp.code() == 200) {
                            total = body.contentLength();
                        }
                    }

                    long chunkBytesRead = 0L;
                    InputStream is = body.byteStream();
                    int read;
                    while ((read = is.read(buf)) != -1) {
                        if (isCancelled(item.videoId)) {
                            throw new IOException("Cancelled");
                        }
                        fos.write(buf, 0, read);
                        downloaded += read;
                        chunkBytesRead += read;

                        long now = System.currentTimeMillis();
                        if (now - lastNotifyMs > 250) {
                            lastNotifyMs = now;
                            item.downloadedBytes = baseOffset + downloaded;
                            upsertItem(item);
                        }
                    }

                    if (resp.code() == 200 || chunkBytesRead == 0) {
                        // Server ignored range and sent the whole body, or hit EOF.
                        break;
                    }
                }
            }
            fos.flush();
        } catch (IOException e) {
            if (partFile.exists()) partFile.delete();
            throw e;
        }

        if (targetFile.exists()) targetFile.delete();
        if (!partFile.renameTo(targetFile)) {
            throw new IOException("Could not finalize file");
        }
        return baseOffset + downloaded;
    }

    private boolean downloadSmallFile(String url, File dest) {
        try {
            Request req = new Request.Builder().url(url).build();
            try (Response resp = httpClient.newCall(req).execute()) {
                if (!resp.isSuccessful() || resp.body() == null) return false;
                try (InputStream is = resp.body().byteStream();
                     FileOutputStream fos = new FileOutputStream(dest)) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = is.read(buf)) != -1) fos.write(buf, 0, n);
                }
                return true;
            }
        } catch (Exception e) {
            return false;
        }
    }

    // -------------------------------------------------------------------------
    // Format selection helpers (prefer MP4/H.264 + AAC for easy Export to MP4)
    // -------------------------------------------------------------------------

    @Nullable
    private StreamFormat pickBestVideo(StreamingManifest manifest, String preferredQuality) {
        if (manifest.videoFormats.isEmpty()) return null;
        int targetHeight = parseHeight(preferredQuality);

        // First try H.264/AVC MP4 formats (best MediaMuxer compatibility).
        StreamFormat best = pickClosestHeight(manifest.videoFormats, targetHeight, true);
        if (best != null) return best;
        return pickClosestHeight(manifest.videoFormats, targetHeight, false);
    }

    @Nullable
    private StreamFormat pickBestMuxed(StreamingManifest manifest, String preferredQuality) {
        if (manifest.muxedFormats.isEmpty()) return null;
        int targetHeight = parseHeight(preferredQuality);
        return pickClosestHeight(manifest.muxedFormats, targetHeight, false);
    }

    @Nullable
    private StreamFormat pickClosestHeight(List<StreamFormat> list, int targetHeight, boolean preferAvcMp4) {
        StreamFormat bestUnder = null;
        StreamFormat smallestOver = null;
        for (StreamFormat f : list) {
            if (f.url == null || f.url.isEmpty()) continue;
            if (preferAvcMp4 && !(isMp4(f.container) && isAvc(f.codecFamily, f.codecs))) continue;
            if (f.height <= targetHeight) {
                if (bestUnder == null || f.height > bestUnder.height
                        || (f.height == bestUnder.height && f.bitrate > bestUnder.bitrate)) {
                    bestUnder = f;
                }
            } else {
                if (smallestOver == null || f.height < smallestOver.height
                        || (f.height == smallestOver.height && f.bitrate < smallestOver.bitrate)) {
                    smallestOver = f;
                }
            }
        }
        return bestUnder != null ? bestUnder : smallestOver;
    }

    @Nullable
    private StreamFormat pickBestAudioForVideo(StreamingManifest manifest, @Nullable StreamFormat video) {
        if (manifest.audioFormats.isEmpty()) return null;
        boolean wantM4a = video != null && isMp4(video.container);
        StreamFormat best = null;
        for (StreamFormat f : manifest.audioFormats) {
            if (f.url == null || f.url.isEmpty()) continue;
            if (wantM4a && !isM4aOrMp4Audio(f)) continue;
            if (best == null || scoreAudio(f) > scoreAudio(best)) best = f;
        }
        return best != null ? best : pickBestAudio(manifest);
    }

    @Nullable
    private StreamFormat pickBestAudio(StreamingManifest manifest) {
        StreamFormat best = null;
        for (StreamFormat f : manifest.audioFormats) {
            if (f.url == null || f.url.isEmpty()) continue;
            if (best == null || scoreAudio(f) > scoreAudio(best)) best = f;
        }
        return best;
    }

    private long scoreAudio(StreamFormat f) {
        long bonus = f.isDefaultAudioTrack ? 1_000_000L : 0L;
        long m4aBonus = isM4aOrMp4Audio(f) ? 200_000L : 0L;
        return bonus + m4aBonus + f.bitrate;
    }

    private int parseHeight(String quality) {
        if (quality == null) return 720;
        if (quality.startsWith("1080")) return 1080;
        if (quality.startsWith("720")) return 720;
        if (quality.startsWith("480")) return 480;
        if (quality.startsWith("360")) return 360;
        if (quality.startsWith("240")) return 240;
        return 720;
    }

    private boolean isMp4(String container) {
        return container != null && container.toLowerCase(Locale.US).contains("mp4");
    }

    private boolean isAvc(String codecFamily, String codecs) {
        String cf = codecFamily != null ? codecFamily.toLowerCase(Locale.US) : "";
        String cs = codecs != null ? codecs.toLowerCase(Locale.US) : "";
        return cf.contains("h.264") || cf.contains("avc") || cs.startsWith("avc");
    }

    private boolean isM4aOrMp4Audio(StreamFormat f) {
        String c = f.container != null ? f.container.toLowerCase(Locale.US) : "";
        String m = f.mimeType != null ? f.mimeType.toLowerCase(Locale.US) : "";
        return c.contains("m4a") || c.contains("mp4") || m.contains("mp4");
    }

    private String safeExt(String raw, String fallback) {
        if (raw == null || raw.trim().isEmpty()) return fallback;
        String clean = raw.toLowerCase(Locale.US).replaceAll("[^a-z0-9]", "");
        return clean.isEmpty() ? fallback : clean;
    }

    private String sanitizeFileName(String title, String fallback) {
        String base = (title != null && !title.trim().isEmpty()) ? title.trim() : fallback;
        String clean = base.replaceAll("[\\\\/:*?\"<>|]", "_").replaceAll("\\s+", " ").trim();
        if (clean.length() > 70) clean = clean.substring(0, 70).trim();
        return clean.isEmpty() ? fallback : clean;
    }

    private void deleteRecursive(File file) {
        if (file == null || !file.exists()) return;
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File c : children) deleteRecursive(c);
            }
        }
        file.delete();
    }

    // -------------------------------------------------------------------------
    // Export from app-private offline storage to user-visible device storage
    // -------------------------------------------------------------------------

    public void exportAudioToStorage(@NonNull OfflineItem item, @NonNull ExportCallback callback) {
        exportExecutor.execute(() -> {
            File src = item.hasAudioFile() ? new File(item.audioFilePath)
                    : (item.hasVideoFile() ? new File(item.videoFilePath) : null);
            if (src == null || !src.exists()) {
                postError(callback, "Offline audio file not found.");
                return;
            }
            String ext = item.hasAudioFile() ? safeExt(item.audioContainer, "m4a") : safeExt(item.videoContainer, "mp4");
            // Always use an audio/* MIME type when inserting into MediaStore.Audio.Media.
            String mime;
            if ("webm".equals(ext)) {
                mime = "audio/webm";
            } else if ("ogg".equals(ext) || "opus".equals(ext)) {
                mime = "audio/ogg";
            } else {
                mime = "audio/mp4";
            }
            if ("mp4".equals(ext)) {
                ext = "m4a";
            }
            String fileName = sanitizeFileName(item.title, item.videoId) + "." + ext;
            try {
                String path = copyToMediaStore(src, fileName, mime, true);
                postSuccess(callback, path);
            } catch (Exception e) {
                postError(callback, e.getMessage() != null ? e.getMessage() : "Audio export failed.");
            }
        });
    }

    public void exportVideoToStorage(@NonNull OfflineItem item, @NonNull ExportCallback callback) {
        exportExecutor.execute(() -> {
            if (!item.hasVideoFile()) {
                postError(callback, "This item is audio-only.");
                return;
            }
            File videoSrc = new File(item.videoFilePath);
            if (!item.hasAudioFile()) {
                // Progressive single file — copy directly!
                String ext = safeExt(item.videoContainer, "mp4");
                String mime = ext.equals("webm") ? "video/webm" : "video/mp4";
                String fileName = sanitizeFileName(item.title, item.videoId) + "." + ext;
                try {
                    String path = copyToMediaStore(videoSrc, fileName, mime, false);
                    postSuccess(callback, path);
                } catch (Exception e) {
                    postError(callback, e.getMessage() != null ? e.getMessage() : "Video export failed.");
                }
                return;
            }

            // Adaptive split video + audio → mux into MP4 with Android MediaMuxer.
            File audioSrc = new File(item.audioFilePath);
            File tempOut = new File(appContext.getCacheDir(), "export_" + item.videoId + ".mp4");
            try {
                muxMp4(videoSrc, audioSrc, tempOut);
                String fileName = sanitizeFileName(item.title, item.videoId) + ".mp4";
                String path = copyToMediaStore(tempOut, fileName, "video/mp4", false);
                tempOut.delete();
                postSuccess(callback, path);
            } catch (Exception e) {
                if (tempOut.exists()) tempOut.delete();
                Log.e(TAG, "MP4 mux failed", e);
                postError(callback, "Could not mux this codec to MP4. Try exporting Audio only or play offline in Watch.");
            }
        });
    }

    private String copyToMediaStore(File src, String fileName, String mimeType, boolean isAudio) throws IOException {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentResolver resolver = appContext.getContentResolver();
            Uri collection = isAudio ? MediaStore.Audio.Media.EXTERNAL_CONTENT_URI : MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
            String relativeDir = (isAudio ? Environment.DIRECTORY_MUSIC : Environment.DIRECTORY_MOVIES) + "/Watch";
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
            values.put(MediaStore.MediaColumns.MIME_TYPE, mimeType);
            values.put(MediaStore.MediaColumns.RELATIVE_PATH, relativeDir);
            values.put(MediaStore.MediaColumns.IS_PENDING, 1);

            Uri uri = resolver.insert(collection, values);
            if (uri == null) throw new IOException("Could not create output file");

            try (InputStream is = new FileInputStream(src);
                 OutputStream os = resolver.openOutputStream(uri)) {
                if (os == null) throw new IOException("Could not open output stream");
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = is.read(buf)) != -1) os.write(buf, 0, n);
                os.flush();
            } catch (IOException e) {
                try { resolver.delete(uri, null, null); } catch (Exception ignored) {}
                throw e;
            }

            ContentValues done = new ContentValues();
            done.put(MediaStore.MediaColumns.IS_PENDING, 0);
            resolver.update(uri, done, null, null);
            return relativeDir + "/" + fileName;
        } else {
            File dir = new File(Environment.getExternalStoragePublicDirectory(
                    isAudio ? Environment.DIRECTORY_MUSIC : Environment.DIRECTORY_MOVIES), "Watch");
            if (!dir.exists()) dir.mkdirs();
            File dest = new File(dir, fileName);
            try (InputStream is = new FileInputStream(src);
                 OutputStream os = new FileOutputStream(dest)) {
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = is.read(buf)) != -1) os.write(buf, 0, n);
                os.flush();
            }
            return dest.getAbsolutePath();
        }
    }

    private void muxMp4(File videoFile, File audioFile, File outputFile) throws IOException {
        MediaExtractor videoExtractor = new MediaExtractor();
        MediaExtractor audioExtractor = new MediaExtractor();
        MediaMuxer muxer = null;
        try {
            videoExtractor.setDataSource(videoFile.getAbsolutePath());
            audioExtractor.setDataSource(audioFile.getAbsolutePath());

            int videoTrackIdx = findTrack(videoExtractor, "video/");
            int audioTrackIdx = findTrack(audioExtractor, "audio/");
            if (videoTrackIdx < 0 || audioTrackIdx < 0) {
                throw new IOException("Missing video or audio track");
            }

            videoExtractor.selectTrack(videoTrackIdx);
            audioExtractor.selectTrack(audioTrackIdx);

            MediaFormat videoFormat = videoExtractor.getTrackFormat(videoTrackIdx);
            MediaFormat audioFormat = audioExtractor.getTrackFormat(audioTrackIdx);

            muxer = new MediaMuxer(outputFile.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int muxVideoTrack = muxer.addTrack(videoFormat);
            int muxAudioTrack = muxer.addTrack(audioFormat);
            muxer.start();

            ByteBuffer buffer = ByteBuffer.allocate(1024 * 1024);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();

            copyTrack(videoExtractor, muxer, muxVideoTrack, buffer, info);
            copyTrack(audioExtractor, muxer, muxAudioTrack, buffer, info);

            muxer.stop();
        } finally {
            try { videoExtractor.release(); } catch (Exception ignored) {}
            try { audioExtractor.release(); } catch (Exception ignored) {}
            if (muxer != null) {
                try { muxer.release(); } catch (Exception ignored) {}
            }
        }
    }

    private int findTrack(MediaExtractor extractor, String mimePrefix) {
        for (int i = 0; i < extractor.getTrackCount(); i++) {
            MediaFormat fmt = extractor.getTrackFormat(i);
            String mime = fmt.getString(MediaFormat.KEY_MIME);
            if (mime != null && mime.startsWith(mimePrefix)) {
                return i;
            }
        }
        return -1;
    }

    private void copyTrack(MediaExtractor extractor, MediaMuxer muxer, int outTrack,
                           ByteBuffer buffer, MediaCodec.BufferInfo info) {
        while (true) {
            buffer.clear();
            int sampleSize = extractor.readSampleData(buffer, 0);
            if (sampleSize < 0) break;
            info.offset = 0;
            info.size = sampleSize;
            info.presentationTimeUs = extractor.getSampleTime();
            info.flags = extractor.getSampleFlags();
            muxer.writeSampleData(outTrack, buffer, info);
            extractor.advance();
        }
    }

    private void postSuccess(ExportCallback cb, String path) {
        mainHandler.post(() -> cb.onSuccess(path));
    }

    private void postError(ExportCallback cb, String msg) {
        mainHandler.post(() -> cb.onError(msg));
    }
}
