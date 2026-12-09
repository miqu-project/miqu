package com.miqu.android.reader.home.utils;
import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
public class PdfIndexDatabaseHelper extends SQLiteOpenHelper {

    private static final String DATABASE_NAME = "pdf_index.db";
    private static final int DATABASE_VERSION = 2; // ⬅️ Increment version for upgrade

    public static final String TABLE_NAME = "pdf_files";
    public static final String COLUMN_ID = "_id";
    public static final String COLUMN_PATH = "path";
    public static final String COLUMN_MODIFIED = "last_modified"; // ⬅️ New column
    public static final String COLUMN_NAME = "name"; // NEW
    public static final String COLUMN_SIZE = "size"; // new

    private static final String TABLE_CREATE =
            "CREATE TABLE " + TABLE_NAME + " (" +
                    COLUMN_ID + " INTEGER PRIMARY KEY AUTOINCREMENT, " +
                    COLUMN_PATH + " TEXT UNIQUE, " +
                    COLUMN_NAME + " TEXT, " +
                    COLUMN_MODIFIED + " INTEGER, " +
                    COLUMN_SIZE + " INTEGER);";

    public PdfIndexDatabaseHelper(Context context) {
        super(context, DATABASE_NAME, null, DATABASE_VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL(TABLE_CREATE);
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // Drop and recreate for simplicity
        db.execSQL("DROP TABLE IF EXISTS " + TABLE_NAME);
        onCreate(db);
    }
}
