package com.miqu.android.gallery.searchactivity;

import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class MediaSearch {

    private static final int MAX_RESULTS = 20;

    // ------------------------------------------------
    // SEARCH IMAGES
    // ------------------------------------------------
    public static List<SuggestionMediaItem> searchImages(Context context, String query) {

        if (query == null || query.length() < 2) {
            return Collections.emptyList();
        }

        List<SuggestionMediaItem> list = new ArrayList<>();

        Uri uri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI;

        String[] projection = {
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.BUCKET_ID,
                MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
                MediaStore.Images.Media.DATE_ADDED
        };

        String selection = MediaStore.Images.Media.DISPLAY_NAME + " LIKE ?";
        String[] selectionArgs = new String[]{"%" + query + "%"};

        try (Cursor cursor = context.getContentResolver().query(
                uri,
                projection,
                selection,
                selectionArgs,
                MediaStore.Images.Media.DATE_ADDED + " DESC"
        )) {

            if (cursor == null) return list;

            int idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID);
            int nameCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME);
            int bucketIdCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_ID);
            int bucketNameCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_DISPLAY_NAME);

            int count = 0;

            while (cursor.moveToNext() && count < MAX_RESULTS) {

                long id = cursor.getLong(idCol);
                String name = cursor.getString(nameCol);
                String albumId = cursor.getString(bucketIdCol);
                String albumName = cursor.getString(bucketNameCol);

                Uri contentUri = ContentUris.withAppendedId(uri, id);

                list.add(new SuggestionMediaItem(
                        SuggestionMediaItem.TYPE_IMAGE,
                        String.valueOf(id),
                        contentUri,
                        name,
                        albumId,
                        albumName
                ));

                count++;
            }
        }

        return list;
    }

    // ------------------------------------------------
    // SEARCH VIDEOS
    // ------------------------------------------------
    public static List<SuggestionMediaItem> searchVideos(Context context, String query) {

        if (query == null || query.length() < 2) {
            return Collections.emptyList();
        }

        List<SuggestionMediaItem> list = new ArrayList<>();

        Uri uri = MediaStore.Video.Media.EXTERNAL_CONTENT_URI;

        String[] projection = {
                MediaStore.Video.Media._ID,
                MediaStore.Video.Media.DISPLAY_NAME,
                MediaStore.Video.Media.BUCKET_ID,
                MediaStore.Video.Media.BUCKET_DISPLAY_NAME,
                MediaStore.Video.Media.DATE_ADDED
        };

        String selection = MediaStore.Video.Media.DISPLAY_NAME + " LIKE ?";
        String[] selectionArgs = new String[]{"%" + query + "%"};

        try (Cursor cursor = context.getContentResolver().query(
                uri,
                projection,
                selection,
                selectionArgs,
                MediaStore.Video.Media.DATE_ADDED + " DESC"
        )) {

            if (cursor == null) return list;

            int idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID);
            int nameCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME);
            int bucketIdCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.BUCKET_ID);
            int bucketNameCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.BUCKET_DISPLAY_NAME);

            int count = 0;

            while (cursor.moveToNext() && count < MAX_RESULTS) {

                long id = cursor.getLong(idCol);
                String name = cursor.getString(nameCol);
                String albumId = cursor.getString(bucketIdCol);
                String albumName = cursor.getString(bucketNameCol);

                Uri contentUri = ContentUris.withAppendedId(uri, id);

                list.add(new SuggestionMediaItem(
                        SuggestionMediaItem.TYPE_VIDEO,
                        String.valueOf(id),
                        contentUri,
                        name,
                        albumId,
                        albumName
                ));

                count++;
            }
        }

        return list;
    }
//    public static List<SuggestionAlbumItem> searchAlbums(Context context, String query) {
//
//        if (query == null || query.length() < 2) {
//            return Collections.emptyList();
//        }
//
//        List<SuggestionAlbumItem> list = new ArrayList<>();
//
//        // Track album data
//        Map<String, Integer> countMap = new HashMap<>();
//        Map<String, String> nameMap = new HashMap<>();
//        Map<String, Uri> coverMap = new HashMap<>();
//
//        Uri uri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
//
//        String[] projection = {
//                MediaStore.Images.Media.BUCKET_ID,
//                MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
//                MediaStore.Images.Media._ID
//        };
//
//        String selection = MediaStore.Images.Media.BUCKET_DISPLAY_NAME + " LIKE ?";
//        String[] selectionArgs = new String[]{"%" + query + "%"};
//
//        try (Cursor cursor = context.getContentResolver().query(
//                uri,
//                projection,
//                selection,
//                selectionArgs,
//                MediaStore.Images.Media.DATE_ADDED + " DESC"
//        )) {
//
//            if (cursor == null) return list;
//
//            int bucketIdCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_ID);
//            int bucketNameCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_DISPLAY_NAME);
//            int idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID);
//
//            while (cursor.moveToNext()) {
//
//                String bucketId = cursor.getString(bucketIdCol);
//                String bucketName = cursor.getString(bucketNameCol);
//                long imageId = cursor.getLong(idCol);
//
//                // Count items
//                countMap.put(bucketId, countMap.getOrDefault(bucketId, 0) + 1);
//
//                // Store name (once)
//                if (!nameMap.containsKey(bucketId)) {
//                    nameMap.put(bucketId, bucketName);
//                }
//
//                // Store cover (latest image only)
//                if (!coverMap.containsKey(bucketId)) {
//                    Uri coverUri = ContentUris.withAppendedId(uri, imageId);
//                    coverMap.put(bucketId, coverUri);
//                }
//            }
//        }
//
//        // Build final list (limit results)
//        int count = 0;
//
//        for (String bucketId : countMap.keySet()) {
//
//            if (count >= MAX_RESULTS) break;
//
//            list.add(new SuggestionAlbumItem(
//                    bucketId,
//                    nameMap.get(bucketId),
//                    countMap.get(bucketId),
//                    coverMap.get(bucketId)
//            ));
//
//            count++;
//        }
//
//        return list;
//    }
}