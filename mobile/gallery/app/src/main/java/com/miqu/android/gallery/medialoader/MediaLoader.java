package com.miqu.android.gallery.medialoader;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;

import com.miqu.android.gallery.galleryview.GalleryMediaItem;
import com.miqu.android.gallery.db.FavoritesDatabase;
import com.miqu.android.gallery.db.PlacesDatabase;
import com.miqu.android.gallery.db.RestoredDatabase;
import com.miqu.android.gallery.db.UserAlbumsDatabase;
import com.miqu.android.gallery.vault.VaultDatabase;
import com.miqu.android.gallery.vault.VaultItem;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

public class MediaLoader {

    private static final String VOLUME_EXTERNAL = "external";
    private static final int RECENTS_LIMIT = 300;

    /**
     * Optimized Sort Order:
     * Prioritizes DATE_TAKEN, then falls back to DATE_MODIFIED, then DATE_ADDED.
     * We use DATE_MODIFIED because many downloaded files keep their original
     * timestamp there, while DATE_ADDED is just the time it hit the phone.
     */
    private final String UNIFIED_SORT_ORDER = "COALESCE(" +
            MediaStore.MediaColumns.DATE_TAKEN + ", " +
            MediaStore.MediaColumns.DATE_MODIFIED + " * 1000, " +
            MediaStore.MediaColumns.DATE_ADDED + " * 1000) DESC";

    public List<GalleryMediaItem> getMediaForAlbum(Context context, String albumId) {
        if (UserAlbumsDatabase.isUserAlbumId(albumId)) {
            long userAlbumId = UserAlbumsDatabase.parseUserAlbumId(albumId);
            List<Long> orderedIds = UserAlbumsDatabase.getInstance(context).getMediaIdsOrdered(userAlbumId);
            return loadMediaByOrderedIds(context, orderedIds);
        }
        if (PlacesDatabase.isPlaceAlbumId(albumId)) {
            String cellKey = PlacesDatabase.parseCellKey(albumId);
            List<Long> ids = PlacesDatabase.getInstance(context).getMediaIdsForCell(cellKey);
            return loadMediaByOrderedIds(context, ids);
        }
        switch (albumId) {
            case "recents":   return loadRecentMediaFast(context);
            case "all":       return loadAllMediaFast(context);
            case "videos":    return loadMediaTypeFast(context, MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO, true);
            case "images":    return loadMediaTypeFast(context, MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE, false);
            case "trash":     return loadTrashedUnified(context);
            case "restored":  return loadRestoredUnified(context);
            case "favorites": return loadFavoritesUnified(context);
            case "vault":     return loadVault(context);
            default:          return loadFolderFast(context, albumId);
        }
    }

    private String[] getBaseProjection() {
        return new String[]{
                MediaStore.Files.FileColumns._ID,
                MediaStore.Files.FileColumns.MEDIA_TYPE,
                MediaStore.MediaColumns.DATE_ADDED,
                MediaStore.MediaColumns.DATE_MODIFIED, // Added for better sorting
                MediaStore.MediaColumns.DATE_TAKEN,
                MediaStore.MediaColumns.WIDTH,
                MediaStore.MediaColumns.HEIGHT,
                MediaStore.MediaColumns.ORIENTATION,
                MediaStore.Video.Media.DURATION
        };
    }

    // ===================================================
    // DATABASE LOADERS
    // ===================================================

    private List<GalleryMediaItem> loadRecentMediaFast(Context context) {
        Uri uri = MediaStore.Files.getContentUri(VOLUME_EXTERNAL);
        String selection = MediaStore.Files.FileColumns.MEDIA_TYPE + " IN ("
                + MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE + ","
                + MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO + ")";

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bundle args = new Bundle();
            args.putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection);
            args.putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, UNIFIED_SORT_ORDER);
            args.putInt(ContentResolver.QUERY_ARG_LIMIT, RECENTS_LIMIT);
            try (Cursor cursor = context.getContentResolver().query(uri, getBaseProjection(), args, null)) {
                return processCursor(cursor, true, false, RECENTS_LIMIT);
            }
        }

        try (Cursor cursor = context.getContentResolver().query(uri, getBaseProjection(), selection, null, UNIFIED_SORT_ORDER)) {
            return processCursor(cursor, true, false, RECENTS_LIMIT);
        }
    }

    private List<GalleryMediaItem> loadAllMediaFast(Context context) {
        Uri uri = MediaStore.Files.getContentUri(VOLUME_EXTERNAL);
        String selection = MediaStore.Files.FileColumns.MEDIA_TYPE + " IN ("
                + MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE + ","
                + MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO + ")";

        try (Cursor cursor = context.getContentResolver().query(uri, getBaseProjection(), selection, null, UNIFIED_SORT_ORDER)) {
            return processCursor(cursor, true, false);
        }
    }

    private List<GalleryMediaItem> loadFolderFast(Context context, String bucketId) {
        Uri uri = MediaStore.Files.getContentUri(VOLUME_EXTERNAL);
        String selection = MediaStore.MediaColumns.BUCKET_ID + "=? AND " +
                MediaStore.Files.FileColumns.MEDIA_TYPE + " IN (" +
                MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE + "," +
                MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO + ")";

        try (Cursor cursor = context.getContentResolver().query(uri, getBaseProjection(), selection, new String[]{bucketId}, UNIFIED_SORT_ORDER)) {
            return processCursor(cursor, true, false);
        }
    }

    private List<GalleryMediaItem> loadFromTypedStore(Context context, Uri uri, boolean isVideo) {
        // Typed stores (Images.Media / Video.Media) don't need MEDIA_TYPE column
        try (Cursor cursor = context.getContentResolver().query(uri, getBaseProjection(), null, null, UNIFIED_SORT_ORDER)) {
            return processCursor(cursor, true, isVideo);
        }
    }

    // ===================================================
    // THE ENGINE (Optimized)
    // ===================================================
// ===================================================
    // DATABASE LOADERS
    // ===================================================

    // ADD THIS NEW METHOD TO REPLACE loadFromTypedStore
    private List<GalleryMediaItem> loadMediaTypeFast(Context context, int mediaType, boolean isVideo) {
        Uri uri = MediaStore.Files.getContentUri(VOLUME_EXTERNAL);
        String selection = MediaStore.Files.FileColumns.MEDIA_TYPE + " = ?";
        String[] selectionArgs = new String[]{ String.valueOf(mediaType) };

        try (Cursor cursor = context.getContentResolver().query(
                uri,
                getBaseProjection(),
                selection,
                selectionArgs,
                UNIFIED_SORT_ORDER)) {

            // We can pass checkMediaType=false because we strictly filtered it in SQL
            return processCursor(cursor, false, isVideo);

        } catch (Exception e) {
            e.printStackTrace();
            return new ArrayList<>();
        }
    }
    private List<GalleryMediaItem> processCursor(Cursor cursor, boolean checkMediaType, boolean forcedIsVideo) {
        return processCursor(cursor, checkMediaType, forcedIsVideo, Integer.MAX_VALUE);
    }

    private List<GalleryMediaItem> processCursor(Cursor cursor, boolean checkMediaType, boolean forcedIsVideo, int maxItems) {
        List<GalleryMediaItem> list = new ArrayList<>();
        if (cursor == null || maxItems <= 0 || !cursor.moveToFirst()) return list;

        // CACHE COLUMN INDICES: Do this once before the loop!
        final int idIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID);
        final int typeIdx = cursor.getColumnIndex(MediaStore.Files.FileColumns.MEDIA_TYPE);
        final int addedIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_ADDED);
        final int modifiedIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED);
        final int takenIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_TAKEN);
        final int widthIdx = cursor.getColumnIndex(MediaStore.MediaColumns.WIDTH);
        final int heightIdx = cursor.getColumnIndex(MediaStore.MediaColumns.HEIGHT);
        final int orientIdx = cursor.getColumnIndex(MediaStore.MediaColumns.ORIENTATION);
        final int durIdx = cursor.getColumnIndex(MediaStore.Video.Media.DURATION);

        do {
            long id = cursor.getLong(idIdx);

            boolean isVideo = forcedIsVideo;
            if (checkMediaType && typeIdx != -1) {
                isVideo = cursor.getInt(typeIdx) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO;
            }

            // DATE LOGIC: Triple fallback for maximum accuracy
            long dateMillis;
            if (takenIdx != -1 && !cursor.isNull(takenIdx) && cursor.getLong(takenIdx) > 0) {
                dateMillis = cursor.getLong(takenIdx);
            } else if (modifiedIdx != -1 && !cursor.isNull(modifiedIdx)) {
                dateMillis = cursor.getLong(modifiedIdx) * 1000L;
            } else {
                dateMillis = cursor.getLong(addedIdx) * 1000L;
            }

            int w = (widthIdx != -1) ? cursor.getInt(widthIdx) : 0;
            int h = (heightIdx != -1) ? cursor.getInt(heightIdx) : 0;
            int rot = (orientIdx != -1) ? cursor.getInt(orientIdx) : 0;
            long dur = (isVideo && durIdx != -1) ? cursor.getLong(durIdx) : 0;

            // Normalize dimensions based on rotation
            if (rot == 90 || rot == 270) {
                int temp = w; w = h; h = temp;
            }

            list.add(new GalleryMediaItem(id, dateMillis, Math.max(w, 1), Math.max(h, 1), isVideo, dur));
        } while (list.size() < maxItems && cursor.moveToNext());

        return list;
    }

    // ===================================================
    // SPECIAL ALBUMS
    // ===================================================

    private List<GalleryMediaItem> loadFavoritesUnified(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Uri uri = MediaStore.Files.getContentUri(VOLUME_EXTERNAL);
            Bundle args = new Bundle();
            args.putString(ContentResolver.QUERY_ARG_SQL_SELECTION, MediaStore.Files.FileColumns.MEDIA_TYPE + " IN (1,3)");
            args.putInt(MediaStore.QUERY_ARG_MATCH_FAVORITE, MediaStore.MATCH_ONLY);
            args.putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, UNIFIED_SORT_ORDER);

            try (Cursor cursor = context.getContentResolver().query(uri, getBaseProjection(), args, null)) {
                return processCursor(cursor, true, false);
            }
        } else {
            // Legacy utilizes the optimized processCursor logic internally now
            return loadLegacyFavorites(context);
        }
    }

    private List<GalleryMediaItem> loadLegacyFavorites(Context context) {
        Set<Long> favoriteIds = FavoritesDatabase.getInstance(context).getAllFavoriteIds();
        if (favoriteIds.isEmpty()) return new ArrayList<>();

        // Convert the Set of IDs into a comma-separated string: "1,2,3,4"
        StringBuilder idList = new StringBuilder();
        for (Long id : favoriteIds) {
            if (idList.length() > 0) idList.append(",");
            idList.append(id);
        }

        Uri uri = MediaStore.Files.getContentUri(VOLUME_EXTERNAL);

        // Let SQL do the heavy lifting: only fetch items where the ID is in our list
        String selection = MediaStore.Files.FileColumns._ID + " IN (" + idList.toString() + ") AND " +
                MediaStore.Files.FileColumns.MEDIA_TYPE + " IN (" +
                MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE + "," +
                MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO + ")";

        try (Cursor cursor = context.getContentResolver().query(
                uri,
                getBaseProjection(),
                selection,
                null,
                UNIFIED_SORT_ORDER)) {
            return processCursor(cursor, true, false);
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    private List<GalleryMediaItem> loadVault(Context context) {
        List<GalleryMediaItem> list = new ArrayList<>();
        List<VaultItem> items = VaultDatabase.getInstance(context).getAll();
        for (VaultItem item : items) {
            if (item.vaultPath == null) continue;
            File file = new File(item.vaultPath);
            if (!file.exists()) continue;
            list.add(new GalleryMediaItem(
                    item.id,
                    item.dateAdded,
                    item.width,
                    item.height,
                    item.isVideo,
                    item.duration,
                    Uri.fromFile(file).toString()
            ));
        }
        return list;
    }

    private List<GalleryMediaItem> loadTrashedUnified(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Uri uri = MediaStore.Files.getContentUri(VOLUME_EXTERNAL);
            Bundle args = new Bundle();
            args.putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_ONLY);
            args.putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "date_expires DESC");

            try (Cursor cursor = context.getContentResolver().query(uri, getBaseProjection(), args, null)) {
                return processCursor(cursor, true, false);
            }
        }
        return loadLegacyTrashUnified(context);
    }

    private List<GalleryMediaItem> loadLegacyTrashUnified(Context context) {
        List<GalleryMediaItem> list = new ArrayList<>();
        File trashFolder = new File(context.getExternalFilesDir(null), ".trash");
        File[] files = trashFolder.listFiles();
        if (files == null) return list;

        for (File file : files) {
            if (file.getName().equals(".nomedia")) continue;
            boolean isVideo = file.getName().toLowerCase().matches(".*\\.(mp4|mkv|avi|mov|webm)$");
            long date = file.lastModified();
            try {
                date = Long.parseLong(file.getName().split("_")[0]);
            } catch (Exception ignored) {}
            list.add(new GalleryMediaItem(file.getAbsolutePath().hashCode(), date, 1, 1, isVideo, 0, Uri.fromFile(file).toString()));
        }
        Collections.sort(list, (a, b) -> Long.compare(b.dateMillis, a.dateMillis));
        return list;
    }

    private List<GalleryMediaItem> loadRestoredUnified(Context context) {
        List<Long> orderedIds = RestoredDatabase.getInstance(context).getRestoredOrderedIds();
        return loadMediaByOrderedIds(context, orderedIds);
    }

    private List<GalleryMediaItem> loadMediaByOrderedIds(Context context, List<Long> orderedIds) {
        if (orderedIds == null || orderedIds.isEmpty()) return new ArrayList<>();

        java.util.Map<Long, GalleryMediaItem> itemById = new java.util.HashMap<>();
        Uri uri = MediaStore.Files.getContentUri(VOLUME_EXTERNAL);
        int chunkSize = 500;
        for (int start = 0; start < orderedIds.size(); start += chunkSize) {
            int end = Math.min(start + chunkSize, orderedIds.size());
            StringBuilder idList = new StringBuilder();
            for (int i = start; i < end; i++) {
                if (idList.length() > 0) idList.append(",");
                idList.append(orderedIds.get(i));
            }
            String selection = MediaStore.Files.FileColumns._ID + " IN (" + idList + ") AND " +
                    MediaStore.Files.FileColumns.MEDIA_TYPE + " IN (" +
                    MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE + "," +
                    MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO + ")";
            try (Cursor cursor = context.getContentResolver().query(
                    uri, getBaseProjection(), selection, null, null)) {
                for (GalleryMediaItem item : processCursor(cursor, true, false)) {
                    itemById.put(item.id, item);
                }
            } catch (Exception ignored) {}
        }

        List<GalleryMediaItem> result = new ArrayList<>();
        for (Long id : orderedIds) {
            GalleryMediaItem item = itemById.get(id);
            if (item != null) {
                result.add(item);
            }
        }
        return result;
    }
}