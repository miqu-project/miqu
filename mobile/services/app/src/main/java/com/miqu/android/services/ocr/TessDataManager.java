package com.miqu.android.services.ocr;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Manages Tesseract traineddata storage, validation, local import, and download
 * inside Miqu Services.
 */
public final class TessDataManager {

    public static final String LANG_ENG = "eng";
    private static final String TRAINED_DATA_FILE = "eng.traineddata";
    private static final String DOWNLOAD_URL =
            "https://github.com/tesseract-ocr/tessdata_fast/raw/main/eng.traineddata";
    // eng.traineddata (fast) is ~4.1 MB; reject empty or tiny HTML/error files.
    private static final long MIN_VALID_BYTES = 512 * 1024L;

    private static final ExecutorService IO_EXECUTOR = Executors.newSingleThreadExecutor();
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

    private TessDataManager() {}

    public interface OperationCallback {
        void onSuccess();
        void onError(@NonNull String message);
    }

    public interface DownloadCallback {
        void onProgress(int percent, long downloadedBytes, long totalBytes);
        void onSuccess();
        void onError(@NonNull String message);
    }

    public static final class DownloadHandle {
        private final AtomicBoolean cancelled = new AtomicBoolean(false);
        private volatile HttpURLConnection connection;

        public void cancel() {
            cancelled.set(true);
            HttpURLConnection c = connection;
            if (c != null) {
                try {
                    c.disconnect();
                } catch (Exception ignored) {}
            }
        }

        public boolean isCancelled() {
            return cancelled.get();
        }
    }

    public static File getTessRootDir(@NonNull Context context) {
        return new File(context.getFilesDir(), "tesseract");
    }

    public static File getTessDataDir(@NonNull Context context) {
        return new File(getTessRootDir(context), "tessdata");
    }

    public static File getTrainedDataFile(@NonNull Context context) {
        return new File(getTessDataDir(context), TRAINED_DATA_FILE);
    }

    public static boolean isInstalled(@NonNull Context context) {
        return isValidTrainedData(getTrainedDataFile(context));
    }

    public static String getInstalledSizeLabel(@NonNull Context context) {
        File file = getTrainedDataFile(context);
        if (!file.exists()) {
            return "";
        }
        double mb = file.length() / (1024.0 * 1024.0);
        return String.format(Locale.US, "%.1f MB", mb);
    }

    public static boolean isValidTrainedData(@NonNull File file) {
        if (!file.exists() || !file.isFile() || file.length() < MIN_VALID_BYTES) {
            return false;
        }
        byte[] header = new byte[16];
        try (FileInputStream fis = new FileInputStream(file)) {
            int read = fis.read(header);
            if (read < 4) {
                return false;
            }
            String prefix = new String(header, 0, read, StandardCharsets.US_ASCII)
                    .trim()
                    .toLowerCase(Locale.US);
            if (prefix.startsWith("<") || prefix.startsWith("{")) {
                return false;
            }
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    public static boolean deleteTrainedData(@NonNull Context context) {
        File file = getTrainedDataFile(context);
        return !file.exists() || file.delete();
    }

    public static void importFromUri(
            @NonNull Context context,
            @NonNull Uri uri,
            @NonNull OperationCallback callback) {
        Context appContext = context.getApplicationContext();
        IO_EXECUTOR.execute(() -> {
            File tessDataDir = getTessDataDir(appContext);
            if (!tessDataDir.exists() && !tessDataDir.mkdirs()) {
                postError(callback, "Could not create tessdata directory.");
                return;
            }
            File tempFile = new File(tessDataDir, TRAINED_DATA_FILE + ".tmp");
            File targetFile = getTrainedDataFile(appContext);

            try (InputStream is = appContext.getContentResolver().openInputStream(uri);
                 OutputStream os = new FileOutputStream(tempFile)) {
                if (is == null) {
                    deleteQuietly(tempFile);
                    postError(callback, "Unable to open selected file.");
                    return;
                }
                byte[] buffer = new byte[8192];
                int read;
                while ((read = is.read(buffer)) != -1) {
                    os.write(buffer, 0, read);
                }
                os.flush();
            } catch (IOException e) {
                deleteQuietly(tempFile);
                postError(callback, "Failed to copy file: " + e.getMessage());
                return;
            }

            if (!isValidTrainedData(tempFile)) {
                deleteQuietly(tempFile);
                postError(callback, "Invalid eng.traineddata file.");
                return;
            }
            if (!replaceFile(tempFile, targetFile)) {
                deleteQuietly(tempFile);
                postError(callback, "Could not save traineddata file.");
                return;
            }
            MAIN_HANDLER.post(callback::onSuccess);
        });
    }

    @NonNull
    public static DownloadHandle downloadEngTrainedData(
            @NonNull Context context,
            @NonNull DownloadCallback callback) {
        Context appContext = context.getApplicationContext();
        DownloadHandle handle = new DownloadHandle();

        IO_EXECUTOR.execute(() -> {
            File tessDataDir = getTessDataDir(appContext);
            if (!tessDataDir.exists() && !tessDataDir.mkdirs()) {
                postDownloadError(callback, "Could not create tessdata directory.");
                return;
            }
            File tempFile = new File(tessDataDir, TRAINED_DATA_FILE + ".tmp");
            File targetFile = getTrainedDataFile(appContext);

            HttpURLConnection conn = null;
            try {
                conn = openFollowingRedirects(DOWNLOAD_URL, handle);
                int code = conn.getResponseCode();
                if (code < 200 || code >= 300) {
                    postDownloadError(callback, "Download failed (HTTP " + code + ").");
                    return;
                }

                long totalBytes = conn.getContentLengthLong();
                long downloaded = 0;
                int lastPercent = -1;

                try (InputStream is = conn.getInputStream();
                     OutputStream os = new FileOutputStream(tempFile)) {
                    byte[] buffer = new byte[8192];
                    int read;
                    while ((read = is.read(buffer)) != -1) {
                        if (handle.isCancelled()) {
                            deleteQuietly(tempFile);
                            return;
                        }
                        os.write(buffer, 0, read);
                        downloaded += read;
                        if (totalBytes > 0) {
                            int percent = (int) ((downloaded * 100L) / totalBytes);
                            if (percent != lastPercent) {
                                lastPercent = percent;
                                long d = downloaded;
                                MAIN_HANDLER.post(() -> callback.onProgress(percent, d, totalBytes));
                            }
                        } else {
                            long d = downloaded;
                            MAIN_HANDLER.post(() -> callback.onProgress(-1, d, -1));
                        }
                    }
                    os.flush();
                }

                if (!isValidTrainedData(tempFile)) {
                    deleteQuietly(tempFile);
                    postDownloadError(callback, "Downloaded file failed validation.");
                    return;
                }
                if (!replaceFile(tempFile, targetFile)) {
                    deleteQuietly(tempFile);
                    postDownloadError(callback, "Could not save traineddata file.");
                    return;
                }

                MAIN_HANDLER.post(callback::onSuccess);
            } catch (IOException e) {
                deleteQuietly(tempFile);
                if (!handle.isCancelled()) {
                    postDownloadError(callback, "Download error: " + e.getMessage());
                }
            } finally {
                handle.connection = null;
                if (conn != null) {
                    conn.disconnect();
                }
            }
        });

        return handle;
    }

    private static HttpURLConnection openFollowingRedirects(String urlStr, DownloadHandle handle) throws IOException {
        String current = urlStr;
        for (int i = 0; i < 6; i++) {
            HttpURLConnection conn = (HttpURLConnection) new URL(current).openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(15_000);
            conn.setReadTimeout(30_000);
            conn.setRequestProperty("User-Agent", "MiquServices-Android/1.0");
            handle.connection = conn;
            int code = conn.getResponseCode();
            if (code == HttpURLConnection.HTTP_MOVED_PERM
                    || code == HttpURLConnection.HTTP_MOVED_TEMP
                    || code == HttpURLConnection.HTTP_SEE_OTHER
                    || code == 307
                    || code == 308) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (loc == null || loc.isEmpty()) {
                    throw new IOException("Redirect without Location header");
                }
                current = new URL(new URL(current), loc).toString();
                continue;
            }
            return conn;
        }
        throw new IOException("Too many redirects");
    }

    private static boolean replaceFile(File tempFile, File targetFile) {
        if (targetFile.exists() && !targetFile.delete()) {
            return false;
        }
        return tempFile.renameTo(targetFile);
    }

    private static void postError(@NonNull OperationCallback callback, @NonNull String message) {
        MAIN_HANDLER.post(() -> callback.onError(message));
    }

    private static void postDownloadError(@NonNull DownloadCallback callback, @NonNull String message) {
        MAIN_HANDLER.post(() -> callback.onError(message));
    }

    private static void deleteQuietly(@Nullable File file) {
        if (file != null && file.exists()) {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
    }
}
