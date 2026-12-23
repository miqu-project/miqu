package com.miqu.android.gallery.main.library;

import android.Manifest;
import android.content.ContentUris;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import android.util.Log;

import androidx.core.content.ContextCompat;
import androidx.exifinterface.media.ExifInterface;

import com.miqu.android.gallery.db.PlacesDatabase;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Scans device photos and videos for embedded GPS metadata, caches results in
 * {@link PlacesDatabase}, and groups geotagged items into place albums.
 */
public class PlacesLoader {

    private static final String TAG = "PlacesLoader";
    private static final Pattern ISO6709_PATTERN =
            Pattern.compile("([+-]\\d+(?:\\.\\d+)?)([+-]\\d+(?:\\.\\d+)?)");

    public static boolean hasMediaLocationPermission(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return true;
        }
        return ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_MEDIA_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    public List<Album> loadPlaces(Context context) {
        PlacesDatabase db = PlacesDatabase.getInstance(context);
        Map<Long, PlacesDatabase.CachedLocation> cached = db.getAllCachedLocations();
        Map<String, PlacesDatabase.PlaceLabel> labels = db.getAllLabels();
        List<PlacesDatabase.CachedLocation> newEntries = new ArrayList<>();

        Uri filesUri = MediaStore.Files.getContentUri("external");
        String[] projection = {
                MediaStore.Files.FileColumns._ID,
                MediaStore.Files.FileColumns.MEDIA_TYPE,
                MediaStore.MediaColumns.DATE_MODIFIED
        };
        String selection = MediaStore.Files.FileColumns.MEDIA_TYPE + " IN (?, ?)";
        String[] selectionArgs = {
                String.valueOf(MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE),
                String.valueOf(MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO)
        };
        String sortOrder = "COALESCE(" +
                MediaStore.MediaColumns.DATE_TAKEN + ", " +
                MediaStore.MediaColumns.DATE_MODIFIED + " * 1000, " +
                MediaStore.MediaColumns.DATE_ADDED + " * 1000) DESC";

        LinkedHashMap<String, Album> clusterMap = new LinkedHashMap<>();

        try (Cursor cursor = context.getContentResolver().query(
                filesUri, projection, selection, selectionArgs, sortOrder)) {
            if (cursor != null) {
                int idCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID);
                int typeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE);
                int modCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED);

                while (cursor.moveToNext()) {
                    long mediaId = cursor.getLong(idCol);
                    int mediaType = cursor.getInt(typeCol);
                    long dateModified = cursor.getLong(modCol);

                    PlacesDatabase.CachedLocation loc = cached.get(mediaId);
                    if (loc == null || loc.dateModified != dateModified) {
                        double[] latLon = readLatLon(context, mediaId, mediaType);
                        if (latLon != null) {
                            String cellKey = PlacesDatabase.makeCellKey(latLon[0], latLon[1]);
                            loc = new PlacesDatabase.CachedLocation(
                                    mediaId, dateModified, true, latLon[0], latLon[1], cellKey);
                        } else {
                            loc = new PlacesDatabase.CachedLocation(
                                    mediaId, dateModified, false, 0, 0, null);
                        }
                        newEntries.add(loc);
                        if (newEntries.size() >= 100) {
                            db.upsertLocations(newEntries);
                            newEntries.clear();
                        }
                    }

                    if (!loc.hasGps || loc.cellKey == null) {
                        continue;
                    }

                    Album existing = clusterMap.get(loc.cellKey);
                    if (existing == null) {
                        Uri coverUri = ContentUris.withAppendedId(filesUri, mediaId);
                        PlacesDatabase.PlaceLabel saved = labels.get(loc.cellKey);
                        String title = saved != null
                                ? saved.label
                                : PlacesDatabase.formatCoordinates(loc.lat, loc.lon);
                        if (saved == null) {
                            db.upsertLabel(loc.cellKey, title, loc.lat, loc.lon, false);
                            labels.put(loc.cellKey, new PlacesDatabase.PlaceLabel(
                                    loc.cellKey, title, loc.lat, loc.lon, false));
                        }
                        clusterMap.put(loc.cellKey, new Album(
                                PlacesDatabase.makePlaceAlbumId(loc.cellKey),
                                title,
                                coverUri,
                                1,
                                false
                        ));
                    } else {
                        existing.setItemCount(existing.getItemCount() + 1);
                    }
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "Error scanning media locations", e);
        }

        if (!newEntries.isEmpty()) {
            db.upsertLocations(newEntries);
        }

        List<Album> result = new ArrayList<>(clusterMap.values());
        result.sort((a, b) -> Integer.compare(b.getItemCount(), a.getItemCount()));
        return result;
    }

    private double[] readLatLon(Context context, long mediaId, int mediaType) {
        if (mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE) {
            return readImageLatLon(context, mediaId);
        }
        if (mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO) {
            return readVideoLatLon(context, mediaId);
        }
        return null;
    }

    private double[] readImageLatLon(Context context, long mediaId) {
        Uri uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, mediaId);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && hasMediaLocationPermission(context)) {
            uri = MediaStore.setRequireOriginal(uri);
        }
        try (InputStream is = context.getContentResolver().openInputStream(uri)) {
            if (is == null) return null;
            ExifInterface exif = new ExifInterface(is);
            float[] latLong = new float[2];
            if (exif.getLatLong(latLong) && isValidLatLon(latLong[0], latLong[1])) {
                return new double[]{latLong[0], latLong[1]};
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private double[] readVideoLatLon(Context context, long mediaId) {
        Uri uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, mediaId);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && hasMediaLocationPermission(context)) {
            uri = MediaStore.setRequireOriginal(uri);
        }
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(context, uri);
            String location = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION);
            if (location == null || location.isEmpty()) return null;
            Matcher matcher = ISO6709_PATTERN.matcher(location);
            if (matcher.find()) {
                double lat = Double.parseDouble(matcher.group(1));
                double lon = Double.parseDouble(matcher.group(2));
                if (isValidLatLon(lat, lon)) {
                    return new double[]{lat, lon};
                }
            }
        } catch (Exception ignored) {
        } finally {
            try {
                retriever.release();
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private boolean isValidLatLon(double lat, double lon) {
        if (Double.isNaN(lat) || Double.isNaN(lon)) return false;
        if (lat < -90 || lat > 90 || lon < -180 || lon > 180) return false;
        return !(Math.abs(lat) < 0.0001 && Math.abs(lon) < 0.0001);
    }
}
