package com.miqu.android.recitation.data.search;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

public class EmbeddingsDatabaseHelper extends SQLiteOpenHelper {

    private static final String DATABASE_NAME = "verse_embeddings.db";
    private static final int DATABASE_VERSION = 1;

    public static final String TABLE_EMBEDDINGS = "verse_embeddings";
    public static final String COL_ID = "id";
    public static final String COL_VERSE_INDEX = "verse_index";
    public static final String COL_SURAH_ID = "surah_id";
    public static final String COL_VERSE_ID = "verse_id";
    public static final String COL_EMBEDDING = "embedding";
    public static final String COL_LANGUAGE = "language";

    public EmbeddingsDatabaseHelper(Context context) {
        super(context, DATABASE_NAME, null, DATABASE_VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE " + TABLE_EMBEDDINGS + " ("
                + COL_ID + " INTEGER PRIMARY KEY AUTOINCREMENT,"
                + COL_VERSE_INDEX + " INTEGER,"
                + COL_SURAH_ID + " INTEGER,"
                + COL_VERSE_ID + " INTEGER,"
                + COL_EMBEDDING + " TEXT,"
                + COL_LANGUAGE + " TEXT,"
                + "UNIQUE(" + COL_VERSE_INDEX + ", " + COL_LANGUAGE + "));");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
    }

    public boolean hasEmbeddingsForLanguage(String language) {
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor cursor = db.query(
                TABLE_EMBEDDINGS,
                new String[]{"COUNT(*)"},
                COL_LANGUAGE + "=?",
                new String[]{language},
                null, null, null)) {
            return cursor.moveToFirst() && cursor.getInt(0) > 0;
        }
    }

    public void insertEmbedding(int verseIndex, int surahId, int verseId, float[] embedding, String language) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues values = new ContentValues();
        values.put(COL_VERSE_INDEX, verseIndex);
        values.put(COL_SURAH_ID, surahId);
        values.put(COL_VERSE_ID, verseId);
        values.put(COL_EMBEDDING, embeddingToString(embedding));
        values.put(COL_LANGUAGE, language);
        db.insertWithOnConflict(TABLE_EMBEDDINGS, null, values, SQLiteDatabase.CONFLICT_REPLACE);
    }

    public static String embeddingToString(float[] embedding) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < embedding.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(embedding[i]);
        }
        return sb.toString();
    }

    public static float[] stringToEmbedding(String str) {
        if (str == null || str.isEmpty()) return new float[0];
        String[] parts = str.split(",");
        float[] out = new float[parts.length];
        for (int i = 0; i < parts.length; i++) {
            out[i] = Float.parseFloat(parts[i]);
        }
        return out;
    }
}
