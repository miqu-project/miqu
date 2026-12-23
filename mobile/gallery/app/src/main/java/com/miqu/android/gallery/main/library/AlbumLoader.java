package com.miqu.android.gallery.main.library;

import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;
import android.util.Log;

import com.miqu.android.gallery.db.UserAlbumsDatabase;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;

public class AlbumLoader {
    private static final String TAG = "AlbumLoader";

    public List<Album> getAllAlbums(Context context) {
        // 1. Get dynamically generated regular albums
        List<Album> albums = getRegularAlbums(context);

        // 2. Get static special albums
        List<Album> specialAlbums = getSpecialAlbums();

        // 3. Add special albums at the beginning (index 0)
        albums.addAll(0, specialAlbums);

        return albums;
    }

    public List<Album> getSpecialAlbums() {
        List<Album> specialAlbums = new ArrayList<>();

        // Size and count are 0 here. Calculating these globally takes too long.
        // It's best to fetch these asynchronously in your Repository if needed.
        specialAlbums.add(new Album("all", "All", null, 0, true));
        specialAlbums.add(new Album("videos", "Videos", null, 0,  true));
        specialAlbums.add(new Album("favorites", "Favorites", null, 0,  true));
        specialAlbums.add(new Album("vault", "Vault", null, 0, true));
        specialAlbums.add(new Album("trash", "Trash", null, 0,  true));
        specialAlbums.add(new Album("restored", "Restored", null, 0, true));

        return specialAlbums;
    }

    public List<Album> getRegularAlbums(Context context) {
        // LinkedHashMap keeps the albums in the exact order they are discovered (newest first!)
        LinkedHashMap<String, Album> albumMap = new LinkedHashMap<>();

        // We intentionally leave out SIZE to save memory and processing time
        String[] projection = {
                MediaStore.Files.FileColumns._ID,
                MediaStore.Files.FileColumns.BUCKET_ID,
                MediaStore.Files.FileColumns.BUCKET_DISPLAY_NAME
        };

        String selection = MediaStore.Files.FileColumns.MEDIA_TYPE + " IN (?, ?)";
        String[] selectionArgs = {
                String.valueOf(MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE),
                String.valueOf(MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO)
        };

        // 🔴 The perfect COALESCE match for your MediaLoader
        String sortOrder = "COALESCE(" +
                MediaStore.MediaColumns.DATE_TAKEN + ", " +
                MediaStore.MediaColumns.DATE_MODIFIED + " * 1000, " +
                MediaStore.MediaColumns.DATE_ADDED + " * 1000) DESC";

        try (Cursor cursor = context.getContentResolver().query(
                MediaStore.Files.getContentUri("external"),
                projection,
                selection,
                selectionArgs,
                sortOrder
        )) {
            if (cursor != null) {
                int idCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID);
                int bucketIdCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.BUCKET_ID);
                int bucketNameCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.BUCKET_DISPLAY_NAME);

                while (cursor.moveToNext()) {
                    String bucketId = cursor.getString(bucketIdCol);
                    if (bucketId == null) {
                        continue;
                    }

                    if (!albumMap.containsKey(bucketId)) {
                        // FIRST TIME seeing this folder -> Grab the cover and start count at 1
                        String bucketName = cursor.getString(bucketNameCol);
                        if (bucketName == null || bucketName.trim().isEmpty()) {
                            bucketName = "Unknown folder";
                        }
                        long id = cursor.getLong(idCol);

                        Uri coverUri = ContentUris.withAppendedId(
                                MediaStore.Files.getContentUri("external"),
                                id
                        );

                        // Start count at 1, pass 0 for size to save performance
                        Album newAlbum = new Album(bucketId, bucketName, coverUri, 1,  false);
                        albumMap.put(bucketId, newAlbum);
                    } else {
                        // ALREADY HAVE the folder -> Just increment the counter
                        Album existingAlbum = albumMap.get(bucketId);
                        if (existingAlbum != null) {
                            existingAlbum.setItemCount(existingAlbum.getItemCount() + 1);
                        }
                    }
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "Error loading regular albums", e);
        }

        // Convert the map values back to a standard List
        return new ArrayList<>(albumMap.values());
    }

    public List<Album> getUserAlbums(Context context) {
        List<Album> result = new ArrayList<>();
        UserAlbumsDatabase db = UserAlbumsDatabase.getInstance(context);
        List<UserAlbumsDatabase.UserAlbumRecord> records = db.getAllAlbums();
        if (records.isEmpty()) return result;

        Uri filesUri = MediaStore.Files.getContentUri("external");
        String[] idProjection = { MediaStore.Files.FileColumns._ID };

        for (UserAlbumsDatabase.UserAlbumRecord record : records) {
            List<Long> orderedIds = db.getMediaIdsOrdered(record.id);
            Uri coverUri = null;
            int validCount = 0;

            if (!orderedIds.isEmpty()) {
                Set<Long> existingIds = new HashSet<>();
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
                            filesUri, idProjection, selection, null, null)) {
                        if (cursor != null) {
                            while (cursor.moveToNext()) {
                                existingIds.add(cursor.getLong(0));
                            }
                        }
                    } catch (Exception e) {
                        Log.e(TAG, "Error resolving user album media", e);
                    }
                }

                validCount = existingIds.size();
                for (Long mediaId : orderedIds) {
                    if (existingIds.contains(mediaId)) {
                        coverUri = ContentUris.withAppendedId(filesUri, mediaId);
                        break;
                    }
                }
            }

            result.add(new Album(record.getAlbumKey(), record.name, coverUri, validCount, false));
        }

        return result;
    }
}