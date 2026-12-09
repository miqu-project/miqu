package com.miqu.android.gallery.storage;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.text.format.DateFormat;
import android.text.format.Formatter;

import androidx.exifinterface.media.ExifInterface;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Scans MediaStore images and videos for storage analytics, app attribution, and metadata inspection.
 */
public class StorageScanner {

    public static final String UNKNOWN_APP_KEY = "__unknown__";
    public static final String UNKNOWN_APP_LABEL = "Unknown / System";

    public static class MetadataRow {
        public final String label;
        public final String value;

        public MetadataRow(String label, String value) {
            this.label = label;
            this.value = value;
        }
    }

    public StorageScanResult scan(Context context) {
        Context appContext = context.getApplicationContext();
        ContentResolver resolver = appContext.getContentResolver();
        PackageManager pm = appContext.getPackageManager();

        List<String> proj = new ArrayList<>();
        proj.add(MediaStore.Files.FileColumns._ID);
        proj.add(MediaStore.Files.FileColumns.MEDIA_TYPE);
        proj.add(MediaStore.Files.FileColumns.DISPLAY_NAME);
        proj.add(MediaStore.Files.FileColumns.MIME_TYPE);
        proj.add(MediaStore.Files.FileColumns.SIZE);
        proj.add(MediaStore.Files.FileColumns.DATE_MODIFIED);
        proj.add(MediaStore.MediaColumns.DATE_TAKEN);
        proj.add(MediaStore.MediaColumns.WIDTH);
        proj.add(MediaStore.MediaColumns.HEIGHT);
        proj.add(MediaStore.MediaColumns.DURATION);
        proj.add(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            proj.add(MediaStore.MediaColumns.RELATIVE_PATH);
            proj.add(MediaStore.MediaColumns.OWNER_PACKAGE_NAME);
        } else {
            proj.add(MediaStore.MediaColumns.DATA);
        }

        StringBuilder selection = new StringBuilder();
        selection.append("(")
                .append(MediaStore.Files.FileColumns.MEDIA_TYPE).append("=? OR ")
                .append(MediaStore.Files.FileColumns.MEDIA_TYPE).append("=?) AND ")
                .append(MediaStore.Files.FileColumns.SIZE).append(">0");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            selection.append(" AND ").append(MediaStore.MediaColumns.IS_PENDING).append("=0");
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            selection.append(" AND ").append(MediaStore.MediaColumns.IS_TRASHED).append("=0");
        }

        String[] selectionArgs = new String[]{
                String.valueOf(MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE),
                String.valueOf(MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO)
        };

        String sortOrder = MediaStore.Files.FileColumns.SIZE + " DESC";

        List<StorageMediaItem> items = new ArrayList<>();
        Map<String, String> appLabelCache = new HashMap<>();
        Map<String, AppAccumulator> appStatsMap = new HashMap<>();

        long totalBytes = 0L;
        long photoBytes = 0L;
        long videoBytes = 0L;
        int photoCount = 0;
        int videoCount = 0;

        Uri filesUri = MediaStore.Files.getContentUri("external");
        try (Cursor cursor = resolver.query(
                filesUri,
                proj.toArray(new String[0]),
                selection.toString(),
                selectionArgs,
                sortOrder)) {
            if (cursor != null) {
                int idCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID);
                int typeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE);
                int nameCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.DISPLAY_NAME);
                int mimeCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.MIME_TYPE);
                int sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE);
                int modCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.DATE_MODIFIED);
                int takenCol = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_TAKEN);
                int widthCol = cursor.getColumnIndex(MediaStore.MediaColumns.WIDTH);
                int heightCol = cursor.getColumnIndex(MediaStore.MediaColumns.HEIGHT);
                int durCol = cursor.getColumnIndex(MediaStore.MediaColumns.DURATION);
                int bucketCol = cursor.getColumnIndex(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME);
                int relPathCol = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                        ? cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                        : -1;
                int ownerCol = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                        ? cursor.getColumnIndex(MediaStore.MediaColumns.OWNER_PACKAGE_NAME)
                        : -1;
                int dataCol = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
                        ? cursor.getColumnIndex(MediaStore.MediaColumns.DATA)
                        : -1;

                while (cursor.moveToNext()) {
                    long id = cursor.getLong(idCol);
                    int mediaType = cursor.getInt(typeCol);
                    boolean isVideo = mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO;
                    long size = cursor.getLong(sizeCol);
                    String name = nameCol >= 0 ? cursor.getString(nameCol) : "";
                    String mime = mimeCol >= 0 ? cursor.getString(mimeCol) : "";
                    long dateMod = modCol >= 0 ? cursor.getLong(modCol) : 0L;
                    long dateTaken = takenCol >= 0 ? cursor.getLong(takenCol) : 0L;
                    int width = widthCol >= 0 ? cursor.getInt(widthCol) : 0;
                    int height = heightCol >= 0 ? cursor.getInt(heightCol) : 0;
                    long duration = durCol >= 0 ? cursor.getLong(durCol) : 0L;
                    String bucket = bucketCol >= 0 ? cursor.getString(bucketCol) : "";

                    String relPath = "";
                    if (relPathCol >= 0) {
                        relPath = cursor.getString(relPathCol);
                    } else if (dataCol >= 0) {
                        String path = cursor.getString(dataCol);
                        if (path != null) {
                            int lastSlash = path.lastIndexOf('/');
                            relPath = lastSlash > 0 ? path.substring(0, lastSlash + 1) : path;
                        }
                    }

                    String ownerPkg = ownerCol >= 0 ? cursor.getString(ownerCol) : null;
                    String pkgKey = TextUtils.isEmpty(ownerPkg) ? UNKNOWN_APP_KEY : ownerPkg;
                    String appLabel = resolveAppLabel(pm, appLabelCache, pkgKey);

                    Uri contentUri = ContentUris.withAppendedId(
                            isVideo ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                                    : MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                            id
                    );

                    StorageMediaItem item = new StorageMediaItem(
                            id, contentUri, name, mime, isVideo, size,
                            dateMod, dateTaken, width, height, duration,
                            bucket, relPath, ownerPkg, appLabel
                    );
                    items.add(item);

                    totalBytes += size;
                    if (isVideo) {
                        videoBytes += size;
                        videoCount++;
                    } else {
                        photoBytes += size;
                        photoCount++;
                    }

                    AppAccumulator acc = appStatsMap.get(pkgKey);
                    if (acc == null) {
                        acc = new AppAccumulator(pkgKey, appLabel);
                        appStatsMap.put(pkgKey, acc);
                    }
                    acc.count++;
                    acc.bytes += size;
                }
            }
        }

        List<StorageScanResult.AppStorageStat> appStats = new ArrayList<>(appStatsMap.size());
        for (AppAccumulator acc : appStatsMap.values()) {
            appStats.add(new StorageScanResult.AppStorageStat(acc.pkgKey, acc.label, acc.count, acc.bytes));
        }
        Collections.sort(appStats, (a, b) -> Long.compare(b.totalBytes, a.totalBytes));

        return new StorageScanResult(items, appStats, totalBytes, photoBytes, videoBytes, photoCount, videoCount);
    }

    private String resolveAppLabel(PackageManager pm, Map<String, String> cache, String pkgKey) {
        if (UNKNOWN_APP_KEY.equals(pkgKey)) {
            return UNKNOWN_APP_LABEL;
        }
        String cached = cache.get(pkgKey);
        if (cached != null) return cached;

        String label = pkgKey;
        try {
            ApplicationInfo info = pm.getApplicationInfo(pkgKey, 0);
            CharSequence cs = pm.getApplicationLabel(info);
            if (!TextUtils.isEmpty(cs)) {
                label = cs.toString();
            }
        } catch (PackageManager.NameNotFoundException ignored) {
            // App may have been uninstalled; keep package name
        }
        cache.put(pkgKey, label);
        return label;
    }

    public List<MetadataRow> inspectMetadata(Context context, StorageMediaItem item) {
        List<MetadataRow> rows = new ArrayList<>();
        rows.add(new MetadataRow("File name", item.displayName.isEmpty() ? "—" : item.displayName));
        rows.add(new MetadataRow("Size", Formatter.formatFileSize(context, item.sizeBytes)
                + " (" + String.format(Locale.US, "%,d bytes", item.sizeBytes) + ")"));
        rows.add(new MetadataRow("Type", item.mimeType.isEmpty() ? (item.isVideo ? "Video" : "Image") : item.mimeType));

        if (item.width > 0 && item.height > 0) {
            rows.add(new MetadataRow("Resolution", item.width + " × " + item.height));
        }
        if (item.isVideo && item.durationMillis > 0) {
            rows.add(new MetadataRow("Duration", formatDuration(item.durationMillis)));
        }
        if (!TextUtils.isEmpty(item.ownerPackage)) {
            String source = item.ownerAppLabel.equals(item.ownerPackage)
                    ? item.ownerPackage
                    : item.ownerAppLabel + " (" + item.ownerPackage + ")";
            rows.add(new MetadataRow("Written by", source));
        } else {
            rows.add(new MetadataRow("Written by", UNKNOWN_APP_LABEL));
        }
        if (!TextUtils.isEmpty(item.bucketName)) {
            rows.add(new MetadataRow("Album / Folder", item.bucketName));
        }
        if (!TextUtils.isEmpty(item.relativePath)) {
            rows.add(new MetadataRow("Location", item.relativePath));
        }
        long dateMillis = item.getBestDateMillis();
        if (dateMillis > 0) {
            rows.add(new MetadataRow("Date", DateFormat.format("MMM d, yyyy • h:mm a", dateMillis).toString()));
        }

        if (item.isVideo) {
            appendVideoMetadata(context, item.uri, rows);
        } else {
            appendImageExif(context, item.uri, rows);
        }
        return rows;
    }

    private void appendImageExif(Context context, Uri uri, List<MetadataRow> rows) {
        try (InputStream is = context.getContentResolver().openInputStream(uri)) {
            if (is == null) return;
            ExifInterface exif = new ExifInterface(is);

            String make = exif.getAttribute(ExifInterface.TAG_MAKE);
            String model = exif.getAttribute(ExifInterface.TAG_MODEL);
            String camera = joinNonEmpty(" ", make, model);
            if (!camera.isEmpty()) {
                rows.add(new MetadataRow("Camera", camera));
            }

            String fNumber = exif.getAttribute(ExifInterface.TAG_F_NUMBER);
            String exposure = exif.getAttribute(ExifInterface.TAG_EXPOSURE_TIME);
            String iso = exif.getAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY);
            String focal = exif.getAttribute(ExifInterface.TAG_FOCAL_LENGTH);

            List<String> shotParts = new ArrayList<>();
            if (!TextUtils.isEmpty(fNumber)) shotParts.add("f/" + fNumber);
            if (!TextUtils.isEmpty(exposure)) shotParts.add(formatExposure(exposure));
            if (!TextUtils.isEmpty(iso)) shotParts.add("ISO " + iso);
            if (!TextUtils.isEmpty(focal)) shotParts.add(focal + "mm");
            if (!shotParts.isEmpty()) {
                rows.add(new MetadataRow("Camera settings", TextUtils.join(" • ", shotParts)));
            }

            String software = exif.getAttribute(ExifInterface.TAG_SOFTWARE);
            if (!TextUtils.isEmpty(software)) {
                rows.add(new MetadataRow("Software", software));
            }

            double[] latLong = exif.getLatLong();
            if (latLong != null) {
                rows.add(new MetadataRow("GPS coordinates",
                        String.format(Locale.US, "%.5f, %.5f", latLong[0], latLong[1])));
            }
        } catch (Exception ignored) {
        }
    }

    private void appendVideoMetadata(Context context, Uri uri, List<MetadataRow> rows) {
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(context, uri);
            String bitrateStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE);
            if (!TextUtils.isEmpty(bitrateStr)) {
                long bps = Long.parseLong(bitrateStr);
                rows.add(new MetadataRow("Bitrate", String.format(Locale.US, "%.2f Mbps", bps / 1_000_000f)));
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                String fps = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE);
                if (!TextUtils.isEmpty(fps)) {
                    rows.add(new MetadataRow("Frame rate", fps + " fps"));
                }
            }
            String hasAudio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO);
            if ("yes".equalsIgnoreCase(hasAudio)) {
                rows.add(new MetadataRow("Audio track", "Present"));
            }
        } catch (Exception ignored) {
        } finally {
            try {
                retriever.release();
            } catch (Exception ignored) {
            }
        }
    }

    public static String formatDuration(long durationMillis) {
        long totalSeconds = durationMillis / 1000L;
        long hours = totalSeconds / 3600L;
        long minutes = (totalSeconds % 3600L) / 60L;
        long seconds = totalSeconds % 60L;
        if (hours > 0) {
            return String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds);
        }
        return String.format(Locale.US, "%d:%02d", minutes, seconds);
    }

    private static String formatExposure(String exposure) {
        try {
            double val = Double.parseDouble(exposure);
            if (val > 0 && val < 1.0) {
                return "1/" + Math.round(1.0 / val) + "s";
            }
            return exposure + "s";
        } catch (NumberFormatException e) {
            return exposure;
        }
    }

    private static String joinNonEmpty(String sep, String a, String b) {
        if (!TextUtils.isEmpty(a) && !TextUtils.isEmpty(b)) {
            if (b.startsWith(a)) return b;
            return a + sep + b;
        }
        if (!TextUtils.isEmpty(a)) return a;
        if (!TextUtils.isEmpty(b)) return b;
        return "";
    }

    private static class AppAccumulator {
        final String pkgKey;
        final String label;
        int count = 0;
        long bytes = 0L;

        AppAccumulator(String pkgKey, String label) {
            this.pkgKey = pkgKey;
            this.label = label;
        }
    }
}
