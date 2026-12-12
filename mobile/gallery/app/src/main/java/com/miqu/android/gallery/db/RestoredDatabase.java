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
 * Tracks MediaStore IDs recently restored from Trash (with restore timestamp)
 * so users can inspect all restored items in one place without losing their
 * original timeline dates.
 */
public class RestoredDatabase extends SQLiteOpenHelper {

    private static final String DATABASE_NAME = "restored.db";
    private static final int DATABASE_VERSION = 1;
    private static final String TABLE_RESTORED = "restored_items";

    private static final String COLUMN_ID = "media_id";
    private static final String COLUMN_RESTORED_AT = "restored_at";

    private static RestoredDatabase instance;

    public static synchronized RestoredDatabase getInstance(Context context) {
        if (instance == null) {
            instance = new RestoredDatabase(context.getApplicationContext());
        }
        return instance;
    }

    private RestoredDatabase(Context context) {
        super(context, DATABASE_NAME, null, DATABASE_VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        String createTable = "CREATE TABLE " + TABLE_RESTORED + " (" +
                COLUMN_ID + " INTEGER PRIMARY KEY, " +
                COLUMN_RESTORED_AT + " INTEGER NOT NULL)";
        db.execSQL(createTable);
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        db.execSQL("DROP TABLE IF EXISTS " + TABLE_RESTORED);
        onCreate(db);
    }

    public void recordRestored(long id) {
        SQLiteDatabase db = this.getWritableDatabase();
        ContentValues values = new ContentValues();
        values.put(COLUMN_ID, id);
        values.put(COLUMN_RESTORED_AT, System.currentTimeMillis());
        db.insertWithOnConflict(TABLE_RESTORED, null, values, SQLiteDatabase.CONFLICT_REPLACE);
    }

    public void recordRestored(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) return;
        SQLiteDatabase db = this.getWritableDatabase();
        long now = System.currentTimeMillis();
        db.beginTransaction();
        try {
            for (Long id : ids) {
                if (id == null) continue;
                ContentValues values = new ContentValues();
                values.put(COLUMN_ID, id);
                values.put(COLUMN_RESTORED_AT, now);
                db.insertWithOnConflict(TABLE_RESTORED, null, values, SQLiteDatabase.CONFLICT_REPLACE);
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    public List<Long> getRestoredOrderedIds() {
        List<Long> ids = new ArrayList<>();
        SQLiteDatabase db = this.getReadableDatabase();
        try (Cursor cursor = db.query(
                TABLE_RESTORED,
                new String[]{COLUMN_ID},
                null,
                null,
                null,
                null,
                COLUMN_RESTORED_AT + " DESC, rowid DESC")) {
            if (cursor != null) {
                while (cursor.moveToNext()) {
                    ids.add(cursor.getLong(0));
                }
            }
        }
        return ids;
    }

    public void removeRestored(long id) {
        SQLiteDatabase db = this.getWritableDatabase();
        db.delete(TABLE_RESTORED, COLUMN_ID + "=?", new String[]{String.valueOf(id)});
    }

    public void clearAll() {
        SQLiteDatabase db = this.getWritableDatabase();
        db.delete(TABLE_RESTORED, null, null);
    }
}
