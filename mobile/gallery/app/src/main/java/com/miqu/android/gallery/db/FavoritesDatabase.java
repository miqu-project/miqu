package com.miqu.android.gallery.db;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.HashSet;
import java.util.Set;

public class FavoritesDatabase extends SQLiteOpenHelper {

    private static final String DATABASE_NAME = "favorites.db";
    // INCREMENTED VERSION: This triggers onUpgrade to wipe the old String table
    private static final int DATABASE_VERSION = 2;
    private static final String TABLE_FAVORITES = "favorites";

    // NEW: We now store the primitive ID!
    private static final String COLUMN_ID = "media_id";

    private static FavoritesDatabase instance;

    public static synchronized FavoritesDatabase getInstance(Context context) {
        if (instance == null) {
            instance = new FavoritesDatabase(context.getApplicationContext());
        }
        return instance;
    }

    private FavoritesDatabase(Context context) {
        super(context, DATABASE_NAME, null, DATABASE_VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        // INTEGER PRIMARY KEY is heavily optimized in SQLite
        String createTable = "CREATE TABLE " + TABLE_FAVORITES + " (" +
                COLUMN_ID + " INTEGER PRIMARY KEY)";
        db.execSQL(createTable);
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        db.execSQL("DROP TABLE IF EXISTS " + TABLE_FAVORITES);
        onCreate(db);
    }

    public void addFavorite(long id) {
        SQLiteDatabase db = this.getWritableDatabase();
        ContentValues values = new ContentValues();
        values.put(COLUMN_ID, id);
        db.insertWithOnConflict(TABLE_FAVORITES, null, values, SQLiteDatabase.CONFLICT_REPLACE);
    }

    public void removeFavorite(long id) {
        SQLiteDatabase db = this.getWritableDatabase();
        db.delete(TABLE_FAVORITES, COLUMN_ID + "=?", new String[]{String.valueOf(id)});
    }

    // NEW HELPER: Instantly checks a single ID without loading the whole list
    public boolean isFavorite(long id) {
        SQLiteDatabase db = this.getReadableDatabase();
        boolean exists = false;
        try (Cursor cursor = db.query(TABLE_FAVORITES, new String[]{COLUMN_ID},
                COLUMN_ID + "=?", new String[]{String.valueOf(id)}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                exists = true;
            }
        }
        return exists;
    }

    public Set<Long> getAllFavoriteIds() {
        Set<Long> ids = new HashSet<>();
        SQLiteDatabase db = this.getReadableDatabase();
        try (Cursor cursor = db.query(TABLE_FAVORITES, new String[]{COLUMN_ID}, null, null, null, null, null)) {
            if (cursor != null) {
                while (cursor.moveToNext()) {
                    ids.add(cursor.getLong(0));
                }
            }
        }
        return ids;
    }
}