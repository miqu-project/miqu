package com.miqu.android.services.voice;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Downloads, verifies, and extracts permissive sherpa-onnx model packs into
 * Miqu Services' shared models directory.
 * Explicitly skips any espeak-ng-data directory so no GPL data is stored.
 */
public final class ModelDownloadManager {

    public static final String KITTEN_URL =
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/kitten-micro-en-v0_8.tar.bz2";
    public static final String KITTEN_SHA256 =
            "85faaea7511ca9d1d2f251fed0a4553bdf0d1ee046102fa60ddd8046c751f76f";

    public static final String LEXICON_URL =
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/lexicon-en-us.txt";
    public static final String LEXICON_SHA256 =
            "8b67ae549a465eee78f92ecb74644ad90c3c58ce65f19c68baf85878a10ef73a";

    public static final String MOONSHINE_URL =
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-moonshine-base-en-quantized-2026-02-27.tar.bz2";
    public static final String MOONSHINE_SHA256 =
            "43232c1d13013d37317163baec3135bd771a186a4356f28c889bab453bb0e891";

    public static final String KROKO_URL =
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-streaming-zipformer-en-kroko-2025-08-06.tar.bz2";
    public static final String KROKO_SHA256 =
            "c8676e5ff9ac2a85296e53ee0fd4d5fb1db6770e7a7647166eeafe349ade6834";

    public interface Callback {
        void onProgress(@NonNull String stage, int percent);
        void onSuccess();
        void onError(@NonNull String message);
    }

    private final Context appContext;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final AtomicBoolean cancelled = new AtomicBoolean(false);

    public ModelDownloadManager(@NonNull Context context) {
        this.appContext = context.getApplicationContext();
    }

    public File getModelsRoot() {
        File base = appContext.getExternalFilesDir(null);
        return new File(base != null ? base : appContext.getFilesDir(), "models");
    }

    public File getKittenDir() {
        return new File(getModelsRoot(), "kitten");
    }

    public File getKokoroDir() {
        return new File(getModelsRoot(), "kokoro");
    }

    public File getZipformerDir() {
        return new File(getModelsRoot(), "zipformer");
    }

    public File getMoonshineDir() {
        return new File(getModelsRoot(), "moonshine");
    }

    public void cancel() {
        cancelled.set(true);
    }

    public void shutdown() {
        cancelled.set(true);
        executor.shutdownNow();
    }

    public void downloadKitten(@NonNull Callback cb) {
        cancelled.set(false);
        executor.execute(() -> {
            File tmpArchive = new File(appContext.getCacheDir(), "kitten_micro.tar.bz2.part");
            File tmpLexicon = new File(appContext.getCacheDir(), "lexicon-en-us.txt.part");
            File targetDir = getKittenDir();
            File tmpExtract = new File(getModelsRoot(), "kitten.tmp");
            try {
                getModelsRoot().mkdirs();
                deleteRecursively(tmpExtract);

                downloadFile(KITTEN_URL, tmpArchive, "Downloading KittenTTS micro...", 0, 72, cb);
                postProgress(cb, "Verifying KittenTTS SHA-256...", 74);
                verifySha256(tmpArchive, KITTEN_SHA256);

                postProgress(cb, "Extracting KittenTTS micro...", 78);
                extractTarBz2StrippingTop(tmpArchive, tmpExtract, true);

                downloadFile(LEXICON_URL, tmpLexicon, "Downloading English lexicon...", 88, 96, cb);
                postProgress(cb, "Verifying lexicon SHA-256...", 97);
                verifySha256(tmpLexicon, LEXICON_SHA256);
                copyFile(tmpLexicon, new File(tmpExtract, "lexicon-en-us.txt"));

                swapDirectory(tmpExtract, targetDir);
                // Remove old Kokoro model pack if present.
                deleteRecursively(getKokoroDir());
                postSuccess(cb);
            } catch (Exception e) {
                deleteRecursively(tmpExtract);
                postError(cb, cancelled.get() ? "Cancelled" : (e.getMessage() != null ? e.getMessage() : "Download failed"));
            } finally {
                //noinspection ResultOfMethodCallIgnored
                tmpArchive.delete();
                //noinspection ResultOfMethodCallIgnored
                tmpLexicon.delete();
            }
        });
    }

    public void downloadMoonshine(@NonNull Callback cb) {
        cancelled.set(false);
        executor.execute(() -> {
            File tmpArchive = new File(appContext.getCacheDir(), "moonshine_base.tar.bz2.part");
            File targetDir = getMoonshineDir();
            File tmpExtract = new File(getModelsRoot(), "moonshine.tmp");
            try {
                getModelsRoot().mkdirs();
                deleteRecursively(tmpExtract);

                downloadFile(MOONSHINE_URL, tmpArchive, "Downloading Moonshine Base STT...", 0, 80, cb);
                postProgress(cb, "Verifying Moonshine SHA-256...", 83);
                verifySha256(tmpArchive, MOONSHINE_SHA256);

                postProgress(cb, "Extracting Moonshine Base STT...", 87);
                extractTarBz2StrippingTop(tmpArchive, tmpExtract, false);

                swapDirectory(tmpExtract, targetDir);
                // Replace the old tiny 20M zipformer model if present.
                deleteRecursively(getZipformerDir());
                postSuccess(cb);
            } catch (Exception e) {
                deleteRecursively(tmpExtract);
                postError(cb, cancelled.get() ? "Cancelled" : (e.getMessage() != null ? e.getMessage() : "Download failed"));
            } finally {
                //noinspection ResultOfMethodCallIgnored
                tmpArchive.delete();
            }
        });
    }

    public void downloadZipformer(@NonNull Callback cb) {
        cancelled.set(false);
        executor.execute(() -> {
            File tmpArchive = new File(appContext.getCacheDir(), "kroko_en.tar.bz2.part");
            File targetDir = getZipformerDir();
            File tmpExtract = new File(getModelsRoot(), "zipformer.tmp");
            try {
                getModelsRoot().mkdirs();
                deleteRecursively(tmpExtract);

                downloadFile(KROKO_URL, tmpArchive, "Downloading Kroko Zipformer STT...", 0, 80, cb);
                postProgress(cb, "Verifying Kroko SHA-256...", 83);
                verifySha256(tmpArchive, KROKO_SHA256);

                postProgress(cb, "Extracting Kroko Zipformer STT...", 87);
                extractTarBz2StrippingTop(tmpArchive, tmpExtract, false);

                swapDirectory(tmpExtract, targetDir);
                postSuccess(cb);
            } catch (Exception e) {
                deleteRecursively(tmpExtract);
                postError(cb, cancelled.get() ? "Cancelled" : (e.getMessage() != null ? e.getMessage() : "Download failed"));
            } finally {
                //noinspection ResultOfMethodCallIgnored
                tmpArchive.delete();
            }
        });
    }

    public void deleteDir(@NonNull File dir) {
        deleteRecursively(dir);
    }

    private void downloadFile(String urlStr,
                              File outFile,
                              String stage,
                              int startPct,
                              int endPct,
                              Callback cb) throws IOException {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(true);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(30000);
            conn.connect();

            int code = conn.getResponseCode();
            if (code >= 300 && code < 400) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (loc == null || loc.isEmpty()) throw new IOException("Redirect without Location");
                downloadFile(loc, outFile, stage, startPct, endPct, cb);
                return;
            }
            if (code != HttpURLConnection.HTTP_OK) {
                throw new IOException("HTTP " + code + " downloading model");
            }

            long total = conn.getContentLengthLong();
            long readSoFar = 0;
            int lastReported = -1;
            byte[] buf = new byte[32 * 1024];

            try (InputStream in = new BufferedInputStream(conn.getInputStream());
                 FileOutputStream out = new FileOutputStream(outFile)) {
                int n;
                while ((n = in.read(buf)) != -1) {
                    if (cancelled.get()) throw new IOException("Download cancelled");
                    out.write(buf, 0, n);
                    readSoFar += n;
                    if (total > 0) {
                        int pct = startPct + (int) ((readSoFar * (endPct - startPct)) / total);
                        if (pct != lastReported) {
                            lastReported = pct;
                            String label = stage + " (" + (readSoFar / (1024 * 1024))
                                    + " / " + (total / (1024 * 1024)) + " MB)";
                            postProgress(cb, label, pct);
                        }
                    }
                }
            }
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private void extractTarBz2StrippingTop(File archive, File destDir, boolean skipEspeak) throws IOException {
        if (!destDir.mkdirs() && !destDir.isDirectory()) {
            throw new IOException("Cannot create extract directory: " + destDir);
        }
        String canonicalDest = destDir.getCanonicalPath() + File.separator;

        try (FileInputStream fin = new FileInputStream(archive);
             BufferedInputStream bin = new BufferedInputStream(fin, 64 * 1024);
             BZip2CompressorInputStream bzin = new BZip2CompressorInputStream(bin, true);
             TarArchiveInputStream tin = new TarArchiveInputStream(bzin)) {
            TarArchiveEntry entry;
            byte[] buf = new byte[32 * 1024];
            while ((entry = tin.getNextEntry()) != null) {
                if (cancelled.get()) throw new IOException("Extraction cancelled");
                String name = entry.getName();
                int slash = name.indexOf('/');
                String stripped = (slash >= 0) ? name.substring(slash + 1) : name;
                if (stripped.isEmpty()) continue;

                // Keep distribution strictly permissive: never store GPL espeak-ng data.
                if (skipEspeak && (stripped.equals("espeak-ng-data") || stripped.startsWith("espeak-ng-data/"))) {
                    continue;
                }

                File out = new File(destDir, stripped);
                String canonicalOut = out.getCanonicalPath();
                if (!canonicalOut.startsWith(canonicalDest)) {
                    throw new IOException("Blocked unsafe tar path: " + name);
                }

                if (entry.isDirectory()) {
                    out.mkdirs();
                } else {
                    File parent = out.getParentFile();
                    if (parent != null) parent.mkdirs();
                    try (FileOutputStream fos = new FileOutputStream(out)) {
                        int n;
                        while ((n = tin.read(buf)) != -1) {
                            if (cancelled.get()) throw new IOException("Extraction cancelled");
                            fos.write(buf, 0, n);
                        }
                    }
                }
            }
        }
    }

    private static void verifySha256(File file, String expectedHex) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] buf = new byte[32 * 1024];
        try (InputStream in = new FileInputStream(file)) {
            int n;
            while ((n = in.read(buf)) != -1) {
                md.update(buf, 0, n);
            }
        }
        StringBuilder sb = new StringBuilder(64);
        for (byte b : md.digest()) {
            sb.append(String.format("%02x", b));
        }
        if (!sb.toString().equalsIgnoreCase(expectedHex)) {
            throw new IOException("SHA-256 mismatch for " + file.getName());
        }
    }

    private static void copyFile(File src, File dst) throws IOException {
        try (InputStream in = new FileInputStream(src);
             FileOutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[16 * 1024];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
        }
    }

    private static void swapDirectory(File tmp, File target) throws IOException {
        deleteRecursively(target);
        if (!tmp.renameTo(target)) {
            throw new IOException("Failed to finalize model directory: " + target.getName());
        }
    }

    private static void deleteRecursively(@Nullable File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) {
                for (File c : children) deleteRecursively(c);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    private void postProgress(Callback cb, String stage, int pct) {
        mainHandler.post(() -> cb.onProgress(stage, pct));
    }

    private void postSuccess(Callback cb) {
        mainHandler.post(cb::onSuccess);
    }

    private void postError(Callback cb, String msg) {
        mainHandler.post(() -> cb.onError(msg));
    }
}
