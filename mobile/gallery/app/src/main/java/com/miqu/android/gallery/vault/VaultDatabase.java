package com.miqu.android.gallery.vault;

import android.content.*;
import android.database.Cursor;
import android.database.sqlite.*;
import java.util.ArrayList;
import java.util.List;

public class VaultDatabase extends SQLiteOpenHelper {

    private static final String DB_NAME = "vault.db";
    private static final int DB_VERSION = 1; // Fresh install version
    private static final String TABLE = "vault_items";

    private static VaultDatabase instance;

    public static synchronized VaultDatabase getInstance(Context context) {
        if (instance == null) {
            instance = new VaultDatabase(context.getApplicationContext());
        }
        return instance;
    }

    private VaultDatabase(Context context) {
        super(context, DB_NAME, null, DB_VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL(
                "CREATE TABLE " + TABLE + " (" +
                        "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                        "original_uri TEXT," +
                        "vault_path TEXT," +
                        "display_name TEXT," +
                        "date_added INTEGER," +
                        "is_video INTEGER," +
                        "duration INTEGER," +
                        "width INTEGER," +
                        "height INTEGER)"
        );
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // Not needed for a fresh install, but good practice to keep empty
    }

    public long insert(VaultItem item) {
        ContentValues values = new ContentValues();
        values.put("original_uri", item.originalUri);
        values.put("vault_path", item.vaultPath);
        values.put("display_name", item.displayName);
        values.put("date_added", item.dateAdded);
        values.put("is_video", item.isVideo ? 1 : 0);
        values.put("duration", item.duration);
        values.put("width", item.width);
        values.put("height", item.height);

        long newId = getWritableDatabase().insert(TABLE, null, values);
        item.id = newId;
        return newId;
    }

    public List<VaultItem> getAll() {
        List<VaultItem> list = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query(TABLE, null, null, null, null, null, "date_added DESC")) {
            if (cursor != null) {
                while (cursor.moveToNext()) {
                    list.add(cursorToItem(cursor));
                }
            }
        }
        return list;
    }

    private VaultItem cursorToItem(Cursor cursor) {
        return new VaultItem(
                cursor.getLong(cursor.getColumnIndexOrThrow("id")),
                cursor.getString(cursor.getColumnIndexOrThrow("original_uri")),
                cursor.getString(cursor.getColumnIndexOrThrow("vault_path")),
                cursor.getString(cursor.getColumnIndexOrThrow("display_name")),
                cursor.getLong(cursor.getColumnIndexOrThrow("date_added")),
                cursor.getInt(cursor.getColumnIndexOrThrow("is_video")) == 1,
                cursor.getLong(cursor.getColumnIndexOrThrow("duration")),
                cursor.getInt(cursor.getColumnIndexOrThrow("width")),
                cursor.getInt(cursor.getColumnIndexOrThrow("height"))
        );
    }

    public VaultItem getById(long id) {
        try (Cursor cursor = getReadableDatabase().query(TABLE, null, "id=?", new String[]{String.valueOf(id)}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                return cursorToItem(cursor);
            }
        }
        return null;
    }

    public void delete(long id) {
        getWritableDatabase().delete(TABLE, "id=?", new String[]{String.valueOf(id)});
    }
}