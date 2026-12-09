package com.miqu.android.reader.home.utils;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

public class PdfIndexRepository {
    private final PdfIndexDatabaseHelper dbHelper;

    public PdfIndexRepository(Context context) {
        this.dbHelper = new PdfIndexDatabaseHelper(context);
    }

    public String getSavedFilePathByName(String name) {
        SQLiteDatabase db = dbHelper.getReadableDatabase();
        Cursor cursor = db.query(
                PdfIndexDatabaseHelper.TABLE_NAME,
                new String[]{PdfIndexDatabaseHelper.COLUMN_PATH},
                PdfIndexDatabaseHelper.COLUMN_NAME + " = ?",
                new String[]{name},
                null, null, null
        );

        if (cursor != null && cursor.moveToFirst()) {
            String path = cursor.getString(0);
            cursor.close();
            return path;
        }

        if (cursor != null) cursor.close();
        return null;
    }
}
