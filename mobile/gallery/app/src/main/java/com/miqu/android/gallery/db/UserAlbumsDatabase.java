package com.miqu.android.gallery.db;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Local SQLite database storing user-created albums ("Your Albums") and the
 * MediaStore IDs assigned to each album. Removing an item or deleting an album
 * never deletes the underlying media files on the device.
 */
public class UserAlbumsDatabase extends SQLiteOpenHelper {

    public static final String USER_ALBUM_PREFIX = "user_album:";

    private static final String DATABASE_NAME = "user_albums.db";
    private static final int DATABASE_VERSION = 1;

    private static final String TABLE_ALBUMS = "user_albums";
    private static final String COL_ID = "id";
    private static final String COL_NAME = "name";
    private static final String COL_CREATED_AT = "created_at";

    private static final String TABLE_ITEMS = "user_album_items";
    private static final String COL_ALBUM_ID = "album_id";
    private static final String COL_MEDIA_ID = "media_id";
    private static final String COL_ADDED_AT = "added_at";

    public static class UserAlbumRecord {
        public final long id;
        public final String name;
        public final long createdAt;

        public UserAlbumRecord(long id, String name, long createdAt) {
            this.id = id;
            this.name = name;
            this.createdAt = createdAt;
        }

        public String getAlbumKey() {
            return makeAlbumKey(id);
        }
    }

    private static UserAlbumsDatabase instance;

    public static synchronized UserAlbumsDatabase getInstance(Context context) {
        if (instance == null) {
            instance = new UserAlbumsDatabase(context.getApplicationContext());
        }
        return instance;
    }

    public static String makeAlbumKey(long albumId) {
        return USER_ALBUM_PREFIX + albumId;
    }

    public static boolean isUserAlbumId(String albumId) {
        return albumId != null && albumId.startsWith(USER_ALBUM_PREFIX);
    }

    public static long parseUserAlbumId(String albumId) {
        if (!isUserAlbumId(albumId)) return -1;
        try {
            return Long.parseLong(albumId.substring(USER_ALBUM_PREFIX.length()));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private UserAlbumsDatabase(Context context) {
        super(context, DATABASE_NAME, null, DATABASE_VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE " + TABLE_ALBUMS + " (" +
                COL_ID + " INTEGER PRIMARY KEY AUTOINCREMENT, " +
                COL_NAME + " TEXT NOT NULL, " +
                COL_CREATED_AT + " INTEGER NOT NULL)");

        db.execSQL("CREATE TABLE " + TABLE_ITEMS + " (" +
                COL_ALBUM_ID + " INTEGER NOT NULL, " +
                COL_MEDIA_ID + " INTEGER NOT NULL, " +
                COL_ADDED_AT + " INTEGER NOT NULL, " +
                "PRIMARY KEY (" + COL_ALBUM_ID + ", " + COL_MEDIA_ID + "))");

        db.execSQL("CREATE INDEX IF NOT EXISTS idx_user_album_items_album " +
                "ON " + TABLE_ITEMS + " (" + COL_ALBUM_ID + ", " + COL_ADDED_AT + " DESC)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        db.execSQL("DROP TABLE IF EXISTS " + TABLE_ITEMS);
        db.execSQL("DROP TABLE IF EXISTS " + TABLE_ALBUMS);
        onCreate(db);
    }

    public long createAlbum(String name) {
        if (name == null) return -1;
        String trimmed = name.trim();
        if (trimmed.isEmpty()) return -1;

        SQLiteDatabase db = getWritableDatabase();
        ContentValues values = new ContentValues();
        values.put(COL_NAME, trimmed);
        values.put(COL_CREATED_AT, System.currentTimeMillis());
        return db.insert(TABLE_ALBUMS, null, values);
    }

    public boolean renameAlbum(long albumId, String newName) {
        if (albumId < 0 || newName == null) return false;
        String trimmed = newName.trim();
        if (trimmed.isEmpty()) return false;

        SQLiteDatabase db = getWritableDatabase();
        ContentValues values = new ContentValues();
        values.put(COL_NAME, trimmed);
        int updated = db.update(TABLE_ALBUMS, values, COL_ID + "=?", new String[]{String.valueOf(albumId)});
        return updated > 0;
    }

    public boolean deleteAlbum(long albumId) {
        if (albumId < 0) return false;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete(TABLE_ITEMS, COL_ALBUM_ID + "=?", new String[]{String.valueOf(albumId)});
            int deleted = db.delete(TABLE_ALBUMS, COL_ID + "=?", new String[]{String.valueOf(albumId)});
            db.setTransactionSuccessful();
            return deleted > 0;
        } finally {
            db.endTransaction();
        }
    }

    public List<UserAlbumRecord> getAllAlbums() {
        List<UserAlbumRecord> list = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor cursor = db.query(
                TABLE_ALBUMS,
                new String[]{COL_ID, COL_NAME, COL_CREATED_AT},
                null,
                null,
                null,
                null,
                COL_CREATED_AT + " DESC, " + COL_ID + " DESC")) {
            if (cursor != null) {
                while (cursor.moveToNext()) {
                    list.add(new UserAlbumRecord(
                            cursor.getLong(0),
                            cursor.getString(1),
                            cursor.getLong(2)
                    ));
                }
            }
        }
        return list;
    }

    public void addMedia(long albumId, Collection<Long> mediaIds) {
        if (albumId < 0 || mediaIds == null || mediaIds.isEmpty()) return;
        SQLiteDatabase db = getWritableDatabase();
        long now = System.currentTimeMillis();
        db.beginTransaction();
        try {
            for (Long mediaId : mediaIds) {
                if (mediaId == null) continue;
                ContentValues values = new ContentValues();
                values.put(COL_ALBUM_ID, albumId);
                values.put(COL_MEDIA_ID, mediaId);
                values.put(COL_ADDED_AT, now);
                db.insertWithOnConflict(TABLE_ITEMS, null, values, SQLiteDatabase.CONFLICT_REPLACE);
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    public void removeMedia(long albumId, Collection<Long> mediaIds) {
        if (albumId < 0 || mediaIds == null || mediaIds.isEmpty()) return;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            for (Long mediaId : mediaIds) {
                if (mediaId == null) continue;
                db.delete(TABLE_ITEMS,
                        COL_ALBUM_ID + "=? AND " + COL_MEDIA_ID + "=?",
                        new String[]{String.valueOf(albumId), String.valueOf(mediaId)});
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    public List<Long> getMediaIdsOrdered(long albumId) {
        List<Long> ids = new ArrayList<>();
        if (albumId < 0) return ids;
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor cursor = db.query(
                TABLE_ITEMS,
                new String[]{COL_MEDIA_ID},
                COL_ALBUM_ID + "=?",
                new String[]{String.valueOf(albumId)},
                null,
                null,
                COL_ADDED_AT + " DESC, rowid DESC")) {
            if (cursor != null) {
                while (cursor.moveToNext()) {
                    ids.add(cursor.getLong(0));
                }
            }
        }
        return ids;
    }
}
