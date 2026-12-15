package com.miqu.android.recitation.data;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import com.miqu.android.recitation.model.CorpusSegment;
import com.miqu.android.recitation.model.QuranWord;
import com.miqu.android.recitation.model.RootEntry;
import com.miqu.android.recitation.model.WordRoot;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class RootsDatabaseHelper extends SQLiteOpenHelper {

    public static final String DATABASE_NAME = "roots.db";
    public static final int DATABASE_VERSION = 1;

    public static final String TABLE_ROOTS = "roots";
    public static final String COL_SURAH = "surah";
    public static final String COL_VERSE = "verse";
    public static final String COL_SURAH_VERSE = "surah:verse";
    public static final String COL_ARABIC = "arabic";
    public static final String COL_ENGLISH = "english";
    public static final String COL_ROOT = "root";
    public static final String COL_POSITION = "position";

    private static volatile RootsDatabaseHelper instance;

    public RootsDatabaseHelper(Context context) {
        super(context, DATABASE_NAME, null, DATABASE_VERSION);
    }

    public static RootsDatabaseHelper getInstance(Context context) {
        if (instance == null) {
            synchronized (RootsDatabaseHelper.class) {
                DatabaseAssetManager.ensureDatabases(context);
                if (instance == null) {
                    instance = new RootsDatabaseHelper(context.getApplicationContext());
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
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_roots_surah_verse ON " + TABLE_ROOTS + " (" + COL_SURAH + ", " + COL_VERSE + ", " + COL_POSITION + ");");
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_roots_root ON " + TABLE_ROOTS + " (" + COL_ROOT + ");");
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_roots_arabic ON " + TABLE_ROOTS + " (" + COL_ARABIC + ");");
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_roots_arabic_loc ON " + TABLE_ROOTS + " (" + COL_ARABIC + ", " + COL_SURAH + ", " + COL_VERSE + ", " + COL_POSITION + ");");
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_roots_root_loc ON " + TABLE_ROOTS + " (" + COL_ROOT + ", " + COL_SURAH + ", " + COL_VERSE + ", " + COL_POSITION + ");");
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_corpus_loc ON corpus_morphology (surah, verse, word);");
        } catch (Exception ignored) {
        }
    }

    public List<WordRoot> getWordsForVerse(int surah, int verse) {
        List<WordRoot> list = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor cursor = db.query(
                TABLE_ROOTS, null,
                COL_SURAH + " = ? AND " + COL_VERSE + " = ?",
                new String[]{String.valueOf(surah), String.valueOf(verse)},
                null, null, COL_POSITION + " ASC")) {
            while (cursor.moveToNext()) {
                list.add(cursorToWordRoot(cursor));
            }
        }
        return list;
    }

    public Map<Integer, List<CorpusSegment>> getCorpusSegmentsForVerse(int surah, int verse) {
        Map<Integer, List<CorpusSegment>> map = new HashMap<>();
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor cursor = db.query(
                "corpus_morphology", null,
                "surah = ? AND verse = ?",
                new String[]{String.valueOf(surah), String.valueOf(verse)},
                null, null, "word ASC, segment ASC")) {
            while (cursor.moveToNext()) {
                CorpusSegment seg = new CorpusSegment(
                        cursor.getInt(cursor.getColumnIndexOrThrow("word")),
                        cursor.getInt(cursor.getColumnIndexOrThrow("segment")),
                        cursor.getString(cursor.getColumnIndexOrThrow("form")),
                        cursor.getString(cursor.getColumnIndexOrThrow("tag")),
                        cursor.getString(cursor.getColumnIndexOrThrow("tag_desc")),
                        cursor.getString(cursor.getColumnIndexOrThrow("features"))
                );
                map.computeIfAbsent(seg.word, k -> new ArrayList<>()).add(seg);
            }
        } catch (Exception ignored) {
        }
        return map;
    }

    public List<WordRoot> getOccurrencesForRoot(String root, int limit, int offset) {
        List<WordRoot> list = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor cursor = db.query(
                TABLE_ROOTS, null,
                COL_ROOT + " = ?",
                new String[]{root.trim()},
                null, null,
                COL_SURAH + " ASC, " + COL_VERSE + " ASC, " + COL_POSITION + " ASC",
                offset + ", " + limit)) {
            while (cursor.moveToNext()) {
                list.add(cursorToWordRoot(cursor));
            }
        }
        return list;
    }

    public List<WordRoot> getExactWordOccurrences(String arabicWord, int limit, int offset) {
        List<WordRoot> list = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor cursor = db.query(
                TABLE_ROOTS, null,
                COL_ARABIC + " = ?",
                new String[]{arabicWord.trim()},
                null, null,
                COL_SURAH + " ASC, " + COL_VERSE + " ASC, " + COL_POSITION + " ASC",
                offset + ", " + limit)) {
            while (cursor.moveToNext()) {
                list.add(cursorToWordRoot(cursor));
            }
        }
        return list;
    }

    public int getExactWordOccurrenceCount(String arabicWord) {
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor cursor = db.rawQuery(
                "SELECT count(*) FROM " + TABLE_ROOTS + " WHERE " + COL_ARABIC + " = ?",
                new String[]{arabicWord.trim()})) {
            if (cursor.moveToFirst()) return cursor.getInt(0);
        }
        return 0;
    }

    public int getRootOccurrenceCount(String root) {
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor cursor = db.rawQuery(
                "SELECT count(*) FROM " + TABLE_ROOTS + " WHERE " + COL_ROOT + " = ?",
                new String[]{root.trim()})) {
            if (cursor.moveToFirst()) return cursor.getInt(0);
        }
        return 0;
    }

    public Map<String, Integer> getOccurrenceCounts(List<String> roots) {
        Map<String, Integer> counts = new HashMap<>();
        if (roots == null || roots.isEmpty()) return counts;
        StringBuilder placeholders = new StringBuilder();
        String[] args = new String[roots.size()];
        for (int i = 0; i < roots.size(); i++) {
            if (i > 0) placeholders.append(",");
            placeholders.append("?");
            args[i] = roots.get(i).trim();
        }
        String sql = "SELECT " + COL_ROOT + ", COUNT(*) FROM " + TABLE_ROOTS
                + " WHERE " + COL_ROOT + " IN (" + placeholders + ") GROUP BY " + COL_ROOT;
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor cursor = db.rawQuery(sql, args)) {
            while (cursor.moveToNext()) {
                String root = cursor.getString(0);
                if (root != null) {
                    counts.put(root.trim(), cursor.getInt(1));
                }
            }
        }
        return counts;
    }

    public List<RootEntry> getRootsByFrequency(String query, int limit) {
        List<RootEntry> list = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        boolean blank = query == null || query.trim().isEmpty();
        String sql = blank
                ? "SELECT root, count(root) as cnt FROM " + TABLE_ROOTS + " WHERE root IS NOT NULL AND root != '' GROUP BY root ORDER BY cnt DESC LIMIT ?"
                : "SELECT root, count(root) as cnt FROM " + TABLE_ROOTS + " WHERE root IS NOT NULL AND root != '' AND root LIKE ? GROUP BY root ORDER BY cnt DESC LIMIT ?";
        String[] args = blank
                ? new String[]{String.valueOf(limit)}
                : new String[]{"%" + query.trim() + "%", String.valueOf(limit)};
        try (Cursor cursor = db.rawQuery(sql, args)) {
            while (cursor.moveToNext()) {
                String root = cursor.getString(0);
                if (root == null) root = "";
                int count = cursor.getInt(1);
                list.add(new RootEntry(root, "", count));
            }
        }
        return list;
    }

    public List<QuranWord> getUniqueWords(String query, int limit) {
        List<QuranWord> list = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        boolean blank = query == null || query.trim().isEmpty();
        String sql = blank
                ? "SELECT arabic, root, count(*) as cnt FROM " + TABLE_ROOTS + " GROUP BY arabic ORDER BY cnt DESC LIMIT ?"
                : "SELECT arabic, root, count(*) as cnt FROM " + TABLE_ROOTS + " WHERE arabic LIKE ? OR root LIKE ? GROUP BY arabic ORDER BY cnt DESC LIMIT ?";
        String[] args;
        if (blank) {
            args = new String[]{String.valueOf(limit)};
        } else {
            String q = "%" + query.trim() + "%";
            args = new String[]{q, q, String.valueOf(limit)};
        }
        try (Cursor cursor = db.rawQuery(sql, args)) {
            while (cursor.moveToNext()) {
                String arabic = cursor.getString(0);
                String root = cursor.getString(1);
                list.add(new QuranWord(
                        arabic == null ? "" : arabic,
                        "",
                        root == null ? "" : root.trim(),
                        cursor.getInt(2)
                ));
            }
        }
        return list;
    }

    private WordRoot cursorToWordRoot(Cursor cursor) {
        return new WordRoot(
                cursor.getInt(cursor.getColumnIndexOrThrow(COL_SURAH)),
                cursor.getInt(cursor.getColumnIndexOrThrow(COL_VERSE)),
                cursor.getString(cursor.getColumnIndexOrThrow(COL_SURAH_VERSE)),
                cursor.getString(cursor.getColumnIndexOrThrow(COL_ARABIC)),
                cursor.getString(cursor.getColumnIndexOrThrow(COL_ENGLISH)),
                cursor.getString(cursor.getColumnIndexOrThrow(COL_ROOT)),
                cursor.getInt(cursor.getColumnIndexOrThrow(COL_POSITION))
        );
    }
}
