package com.miqu.android.gallery.searchactivity;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Unified MediaStore search engine aligned with {@code MediaLoader}:
 * queries {@code MediaStore.Files} with the same timestamp sort order,
 * SQL-level {@code QUERY_ARG_LIMIT} on Android 11+, and defensive error handling.
 */
public class MediaSearch {

    private static final String VOLUME_EXTERNAL = "external";
    public static final int DEFAULT_MAX_RESULTS = 36;
    private static final int MAX_TYPED_RESULTS = 30;

    private static final String UNIFIED_SORT_ORDER = "COALESCE(" +
            MediaStore.MediaColumns.DATE_TAKEN + ", " +
            MediaStore.MediaColumns.DATE_MODIFIED + " * 1000, " +
            MediaStore.MediaColumns.DATE_ADDED + " * 1000) DESC";

    private static final String[] PROJECTION = {
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.MEDIA_TYPE,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.BUCKET_ID,
            MediaStore.MediaColumns.BUCKET_DISPLAY_NAME,
            MediaStore.MediaColumns.DATE_ADDED,
            MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.DATE_TAKEN,
            MediaStore.Video.Media.DURATION
    };

    public static List<SuggestionMediaItem> searchImages(Context context, String query) {
        return searchMedia(context, query, true, false, MAX_TYPED_RESULTS);
    }

    public static List<SuggestionMediaItem> searchVideos(Context context, String query) {
        return searchMedia(context, query, false, true, MAX_TYPED_RESULTS);
    }

    public static List<SuggestionMediaItem> searchMedia(
            Context context,
            String query,
            boolean includeImages,
            boolean includeVideos
    ) {
        return searchMedia(context, query, includeImages, includeVideos, DEFAULT_MAX_RESULTS);
    }

    public static List<SuggestionMediaItem> searchMedia(
            Context context,
            String query,
            boolean includeImages,
            boolean includeVideos,
            int maxResults
    ) {
        if (context == null || query == null || maxResults <= 0 || (!includeImages && !includeVideos)) {
            return Collections.emptyList();
        }
        String trimmed = query.trim();
        if (trimmed.length() < 2) {
            return Collections.emptyList();
        }

        Uri uri = MediaStore.Files.getContentUri(VOLUME_EXTERNAL);
        String typeClause;
        if (includeImages && includeVideos) {
            typeClause = MediaStore.Files.FileColumns.MEDIA_TYPE + " IN ("
                    + MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE + ","
                    + MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO + ")";
        } else if (includeImages) {
            typeClause = MediaStore.Files.FileColumns.MEDIA_TYPE + " = "
                    + MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE;
        } else {
            typeClause = MediaStore.Files.FileColumns.MEDIA_TYPE + " = "
                    + MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO;
        }

        String selection = typeClause + " AND " + MediaStore.MediaColumns.DISPLAY_NAME + " LIKE ?";
        String[] selectionArgs = new String[]{"%" + trimmed + "%"};

        ContentResolver resolver = context.getContentResolver();
        try (Cursor cursor = queryUnified(resolver, uri, selection, selectionArgs, maxResults)) {
            return processCursor(cursor, maxResults);
        } catch (Exception e) {
            e.printStackTrace();
            return Collections.emptyList();
        }
    }

    private static Cursor queryUnified(
            ContentResolver resolver,
            Uri uri,
            String selection,
            String[] selectionArgs,
            int limit
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bundle args = new Bundle();
            args.putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection);
            args.putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, selectionArgs);
            args.putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, UNIFIED_SORT_ORDER);
            args.putInt(ContentResolver.QUERY_ARG_LIMIT, limit);
            return resolver.query(uri, PROJECTION, args, null);
        }
        return resolver.query(uri, PROJECTION, selection, selectionArgs, UNIFIED_SORT_ORDER);
    }

    private static List<SuggestionMediaItem> processCursor(Cursor cursor, int maxResults) {
        List<SuggestionMediaItem> list = new ArrayList<>();
        if (cursor == null || !cursor.moveToFirst()) {
            return list;
        }

        final int idCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID);
        final int typeCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.MEDIA_TYPE);
        final int nameCol = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME);
        final int bucketIdCol = cursor.getColumnIndex(MediaStore.MediaColumns.BUCKET_ID);
        final int bucketNameCol = cursor.getColumnIndex(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME);
        final int dateAddedCol = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_ADDED);
        final int dateModifiedCol = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED);
        final int dateTakenCol = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_TAKEN);
        final int durationCol = cursor.getColumnIndex(MediaStore.Video.Media.DURATION);

        final Uri imageBase = MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
        final Uri videoBase = MediaStore.Video.Media.EXTERNAL_CONTENT_URI;

        do {
            long id = cursor.getLong(idCol);
            boolean isVideo = typeCol != -1
                    && cursor.getInt(typeCol) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO;

            String name = nameCol != -1 ? cursor.getString(nameCol) : null;
            String albumId = bucketIdCol != -1 ? cursor.getString(bucketIdCol) : null;
            String albumName = bucketNameCol != -1 ? cursor.getString(bucketNameCol) : null;

            long sortSeconds;
            if (dateTakenCol != -1 && !cursor.isNull(dateTakenCol) && cursor.getLong(dateTakenCol) > 0) {
                sortSeconds = cursor.getLong(dateTakenCol) / 1000L;
            } else if (dateModifiedCol != -1 && !cursor.isNull(dateModifiedCol)) {
                sortSeconds = cursor.getLong(dateModifiedCol);
            } else if (dateAddedCol != -1 && !cursor.isNull(dateAddedCol)) {
                sortSeconds = cursor.getLong(dateAddedCol);
            } else {
                sortSeconds = 0L;
            }

            long durationMs = (isVideo && durationCol != -1 && !cursor.isNull(durationCol))
                    ? cursor.getLong(durationCol)
                    : 0L;

            Uri contentUri = ContentUris.withAppendedId(isVideo ? videoBase : imageBase, id);

            list.add(new SuggestionMediaItem(
                    isVideo ? SuggestionMediaItem.TYPE_VIDEO : SuggestionMediaItem.TYPE_IMAGE,
                    String.valueOf(id),
                    contentUri,
                    name,
                    albumId,
                    albumName,
                    sortSeconds,
                    durationMs
            ));
        } while (list.size() < maxResults && cursor.moveToNext());

        return list;
    }
}
