package com.miqu.android.recitation.data;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import com.miqu.android.recitation.model.Verse;

import java.util.ArrayList;
import java.util.List;

public class QuranDatabaseHelper extends SQLiteOpenHelper {

    public static final String DATABASE_NAME = "quran.db";
    public static final int DATABASE_VERSION = 1;

    public static final String TABLE_VERSES = "Verses";
    public static final String COL_ID = "id";
    public static final String COL_SURAH_NUMBER = "surah_number";
    public static final String COL_VERSE_NUMBER = "verse_number";
    public static final String COL_ARABIC = "arabic";
    public static final String COL_ENGLISH = "english";
    public static final String COL_ENGLISH_Y = "english_y";
    public static final String COL_ENGLISH_PICKTHALL = "english_pickthall";
    public static final String COL_ENGLISH_SHAKIR = "english_shakir";
    public static final String COL_INDONESIAN = "indonesian";
    public static final String COL_URDU = "urdu";
    public static final String COL_URDU_JALANDHRY = "urdu_jalandhry";
    public static final String COL_ASSAMESE = "assamese";
    public static final String COL_BENGALI = "bengali";

    private static volatile QuranDatabaseHelper instance;

    public QuranDatabaseHelper(Context context) {
        super(context, DATABASE_NAME, null, DATABASE_VERSION);
    }

    public static QuranDatabaseHelper getInstance(Context context) {
        if (instance == null) {
            synchronized (QuranDatabaseHelper.class) {
                DatabaseAssetManager.ensureDatabases(context);
                if (instance == null) {
                    instance = new QuranDatabaseHelper(context.getApplicationContext());
                }
            }
        }
        return instance;
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        ensureIndices(db);
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        ensureIndices(db);
    }

    @Override
    public void onOpen(SQLiteDatabase db) {
        super.onOpen(db);
        ensureIndices(db);
    }

    private void ensureIndices(SQLiteDatabase db) {
        try {
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_verses_surah ON " + TABLE_VERSES + " (" + COL_SURAH_NUMBER + ");");
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_verses_surah_verse ON " + TABLE_VERSES + " (" + COL_SURAH_NUMBER + ", " + COL_VERSE_NUMBER + ");");
        } catch (Exception ignored) {
        }
    }

    public List<Verse> getVersesForSurah(int surahNumber) {
        List<Verse> list = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor cursor = db.query(
                TABLE_VERSES,
                null,
                COL_SURAH_NUMBER + " = ?",
                new String[]{String.valueOf(surahNumber)},
                null, null,
                COL_VERSE_NUMBER + " ASC")) {
            while (cursor.moveToNext()) {
                list.add(cursorToVerse(cursor));
            }
        }
        return list;
    }

    public Verse getVerseBySurahAndNumber(int surahNumber, int verseNumber) {
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor cursor = db.query(
                TABLE_VERSES,
                null,
                COL_SURAH_NUMBER + " = ? AND " + COL_VERSE_NUMBER + " = ?",
                new String[]{String.valueOf(surahNumber), String.valueOf(verseNumber)},
                null, null, null)) {
            if (cursor.moveToFirst()) {
                return cursorToVerse(cursor);
            }
        }
        return null;
    }

    public Verse getVerseById(int id) {
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor cursor = db.query(
                TABLE_VERSES,
                null,
                COL_ID + " = ?",
                new String[]{String.valueOf(id)},
                null, null, null)) {
            if (cursor.moveToFirst()) {
                return cursorToVerse(cursor);
            }
        }
        return null;
    }

    public List<Verse> searchVerses(String query, int limit) {
        List<Verse> list = new ArrayList<>();
        String trimmed = query == null ? "" : query.trim();
        if (trimmed.isEmpty()) return list;

        SQLiteDatabase db = getReadableDatabase();
        String wildcard = "%" + trimmed + "%";
        try (Cursor cursor = db.query(
                TABLE_VERSES,
                null,
                COL_ARABIC + " LIKE ? OR " + COL_ENGLISH + " LIKE ? OR " + COL_ENGLISH_Y + " LIKE ? OR "
                        + COL_ENGLISH_PICKTHALL + " LIKE ? OR " + COL_ENGLISH_SHAKIR + " LIKE ? OR "
                        + COL_BENGALI + " LIKE ? OR " + COL_URDU + " LIKE ? OR " + COL_URDU_JALANDHRY + " LIKE ? OR "
                        + COL_INDONESIAN + " LIKE ? OR " + COL_ASSAMESE + " LIKE ?",
                new String[]{wildcard, wildcard, wildcard, wildcard, wildcard, wildcard, wildcard, wildcard, wildcard, wildcard},
                null, null,
                COL_SURAH_NUMBER + " ASC, " + COL_VERSE_NUMBER + " ASC",
                String.valueOf(limit))) {
            while (cursor.moveToNext()) {
                list.add(cursorToVerse(cursor));
            }
        }
        return list;
    }

    public java.util.Map<String, Integer> getEnglishWordFrequencies() {
        java.util.Map<String, Integer> freq = new java.util.HashMap<>();
        SQLiteDatabase db = getReadableDatabase();
        String[] cols = {COL_ENGLISH, COL_ENGLISH_Y, COL_ENGLISH_PICKTHALL, COL_ENGLISH_SHAKIR};
        java.util.regex.Pattern split = java.util.regex.Pattern.compile("[^a-z]+");
        try (Cursor cursor = db.query(TABLE_VERSES, cols, null, null, null, null, null)) {
            while (cursor.moveToNext()) {
                for (int i = 0; i < cols.length; i++) {
                    String text = cursor.getString(i);
                    if (text == null || text.isEmpty()) continue;
                    String[] words = split.split(text.toLowerCase(java.util.Locale.ROOT));
                    for (String w : words) {
                        if (w.length() >= 4) {
                            Integer prev = freq.get(w);
                            freq.put(w, prev == null ? 1 : prev + 1);
                        }
                    }
                }
            }
        }
        return freq;
    }

    private Verse cursorToVerse(Cursor cursor) {
        int jalandhryIdx = cursor.getColumnIndex(COL_URDU_JALANDHRY);
        String urduJalandhry = jalandhryIdx >= 0 ? cursor.getString(jalandhryIdx) : "";
        int pickthallIdx = cursor.getColumnIndex(COL_ENGLISH_PICKTHALL);
        String englishPickthall = pickthallIdx >= 0 ? cursor.getString(pickthallIdx) : "";
        int shakirIdx = cursor.getColumnIndex(COL_ENGLISH_SHAKIR);
        String englishShakir = shakirIdx >= 0 ? cursor.getString(shakirIdx) : "";
        return new Verse(
                cursor.getInt(cursor.getColumnIndexOrThrow(COL_ID)),
                cursor.getInt(cursor.getColumnIndexOrThrow(COL_SURAH_NUMBER)),
                cursor.getInt(cursor.getColumnIndexOrThrow(COL_VERSE_NUMBER)),
                cursor.getString(cursor.getColumnIndexOrThrow(COL_ARABIC)),
                cursor.getString(cursor.getColumnIndexOrThrow(COL_ENGLISH)),
                cursor.getString(cursor.getColumnIndexOrThrow(COL_ENGLISH_Y)),
                englishPickthall,
                englishShakir,
                cursor.getString(cursor.getColumnIndexOrThrow(COL_INDONESIAN)),
                cursor.getString(cursor.getColumnIndexOrThrow(COL_URDU)),
                urduJalandhry,
                cursor.getString(cursor.getColumnIndexOrThrow(COL_ASSAMESE)),
                cursor.getString(cursor.getColumnIndexOrThrow(COL_BENGALI))
        );
    }
}
