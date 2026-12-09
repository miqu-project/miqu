package com.miqu.android.doctor.data;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class NotesDatabaseHelper extends SQLiteOpenHelper {

    private static final String DATABASE_NAME = "doctor_notes.db";
    private static final int DATABASE_VERSION = 2;

    public static final String TABLE_NOTEBOOKS = "notebooks";
    public static final String COL_NB_ID = "id";
    public static final String COL_NB_NAME = "name";
    public static final String COL_NB_ICON = "icon";
    public static final String COL_NB_IS_BUILT_IN = "is_built_in";
    public static final String COL_NB_CREATED_AT = "created_at";
    public static final String COL_NB_UPDATED_AT = "updated_at";

    public static final String TABLE_NOTES = "notes";
    public static final String COL_ID = "id";
    public static final String COL_NOTEBOOK_ID = "notebook_id";
    public static final String COL_TITLE = "title";
    public static final String COL_CONTENT = "content";
    public static final String COL_CATEGORY = "category";
    public static final String COL_IS_PINNED = "is_pinned";
    public static final String COL_IS_BUILT_IN = "is_built_in";
    public static final String COL_CREATED_AT = "created_at";
    public static final String COL_UPDATED_AT = "updated_at";

    public static final long NOTEBOOK_ID_CLINICAL_GUIDES = 1L;
    public static final long NOTEBOOK_ID_GENERAL = 2L;

    private static volatile NotesDatabaseHelper instance;
    private final Context context;

    public NotesDatabaseHelper(Context context) {
        super(context, DATABASE_NAME, null, DATABASE_VERSION);
        this.context = context;
    }

    public static NotesDatabaseHelper getInstance(Context context) {
        if (instance == null) {
            synchronized (NotesDatabaseHelper.class) {
                if (instance == null) {
                    instance = new NotesDatabaseHelper(context.getApplicationContext());
                }
            }
        }
        return instance;
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        String createNotebooksSql = "CREATE TABLE " + TABLE_NOTEBOOKS + " ("
                + COL_NB_ID + " INTEGER PRIMARY KEY AUTOINCREMENT,"
                + COL_NB_NAME + " TEXT NOT NULL,"
                + COL_NB_ICON + " TEXT NOT NULL DEFAULT 'folder',"
                + COL_NB_IS_BUILT_IN + " INTEGER NOT NULL DEFAULT 0,"
                + COL_NB_CREATED_AT + " INTEGER NOT NULL,"
                + COL_NB_UPDATED_AT + " INTEGER NOT NULL"
                + ");";
        db.execSQL(createNotebooksSql);

        String createNotesSql = "CREATE TABLE " + TABLE_NOTES + " ("
                + COL_ID + " INTEGER PRIMARY KEY AUTOINCREMENT,"
                + COL_NOTEBOOK_ID + " INTEGER NOT NULL DEFAULT " + NOTEBOOK_ID_GENERAL + ","
                + COL_TITLE + " TEXT NOT NULL,"
                + COL_CONTENT + " TEXT NOT NULL,"
                + COL_CATEGORY + " TEXT NOT NULL DEFAULT 'General',"
                + COL_IS_PINNED + " INTEGER NOT NULL DEFAULT 0,"
                + COL_IS_BUILT_IN + " INTEGER NOT NULL DEFAULT 0,"
                + COL_CREATED_AT + " INTEGER NOT NULL,"
                + COL_UPDATED_AT + " INTEGER NOT NULL,"
                + "FOREIGN KEY (" + COL_NOTEBOOK_ID + ") REFERENCES " + TABLE_NOTEBOOKS + " (" + COL_NB_ID + ")"
                + ");";
        db.execSQL(createNotesSql);

        db.execSQL("CREATE INDEX idx_notes_notebook ON " + TABLE_NOTES + " (" + COL_NOTEBOOK_ID + ");");
        db.execSQL("CREATE INDEX idx_notes_pinned_updated ON " + TABLE_NOTES + " (" + COL_IS_PINNED + ", " + COL_UPDATED_AT + ");");
        db.execSQL("CREATE INDEX idx_notes_title ON " + TABLE_NOTES + " (" + COL_TITLE + ");");

        long now = System.currentTimeMillis();
        ContentValues cvGuides = new ContentValues();
        cvGuides.put(COL_NB_ID, NOTEBOOK_ID_CLINICAL_GUIDES);
        cvGuides.put(COL_NB_NAME, "Clinical Guides");
        cvGuides.put(COL_NB_ICON, "book");
        cvGuides.put(COL_NB_IS_BUILT_IN, 1);
        cvGuides.put(COL_NB_CREATED_AT, now);
        cvGuides.put(COL_NB_UPDATED_AT, now);
        db.insert(TABLE_NOTEBOOKS, null, cvGuides);

        ContentValues cvGeneral = new ContentValues();
        cvGeneral.put(COL_NB_ID, NOTEBOOK_ID_GENERAL);
        cvGeneral.put(COL_NB_NAME, "General");
        cvGeneral.put(COL_NB_ICON, "folder");
        cvGeneral.put(COL_NB_IS_BUILT_IN, 0);
        cvGeneral.put(COL_NB_CREATED_AT, now);
        cvGeneral.put(COL_NB_UPDATED_AT, now);
        db.insert(TABLE_NOTEBOOKS, null, cvGeneral);

        seedBuiltInNotes(db);
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            String createNotebooksSql = "CREATE TABLE IF NOT EXISTS " + TABLE_NOTEBOOKS + " ("
                    + COL_NB_ID + " INTEGER PRIMARY KEY AUTOINCREMENT,"
                    + COL_NB_NAME + " TEXT NOT NULL,"
                    + COL_NB_ICON + " TEXT NOT NULL DEFAULT 'folder',"
                    + COL_NB_IS_BUILT_IN + " INTEGER NOT NULL DEFAULT 0,"
                    + COL_NB_CREATED_AT + " INTEGER NOT NULL,"
                    + COL_NB_UPDATED_AT + " INTEGER NOT NULL"
                    + ");";
            db.execSQL(createNotebooksSql);

            long now = System.currentTimeMillis();
            db.execSQL("INSERT OR IGNORE INTO " + TABLE_NOTEBOOKS + " (" + COL_NB_ID + ", " + COL_NB_NAME + ", " + COL_NB_ICON + ", " + COL_NB_IS_BUILT_IN + ", " + COL_NB_CREATED_AT + ", " + COL_NB_UPDATED_AT + ") VALUES (" + NOTEBOOK_ID_CLINICAL_GUIDES + ", 'Clinical Guides', 'book', 1, " + now + ", " + now + ");");
            db.execSQL("INSERT OR IGNORE INTO " + TABLE_NOTEBOOKS + " (" + COL_NB_ID + ", " + COL_NB_NAME + ", " + COL_NB_ICON + ", " + COL_NB_IS_BUILT_IN + ", " + COL_NB_CREATED_AT + ", " + COL_NB_UPDATED_AT + ") VALUES (" + NOTEBOOK_ID_GENERAL + ", 'General', 'folder', 0, " + now + ", " + now + ");");

            db.execSQL("ALTER TABLE " + TABLE_NOTES + " ADD COLUMN " + COL_NOTEBOOK_ID + " INTEGER NOT NULL DEFAULT " + NOTEBOOK_ID_GENERAL + ";");
            db.execSQL("UPDATE " + TABLE_NOTES + " SET " + COL_NOTEBOOK_ID + " = " + NOTEBOOK_ID_CLINICAL_GUIDES + " WHERE " + COL_IS_BUILT_IN + " = 1;");
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_notes_notebook ON " + TABLE_NOTES + " (" + COL_NOTEBOOK_ID + ");");
        }
    }

    private void seedBuiltInNotes(SQLiteDatabase db) {
        String[][] assetNotes = {
                {"rabies_pep_protocol.md", "Emergency / Vaccine"},
                {"pregnancy_reference.md", "Obstetrics"},
                {"emergency_drugs.md", "Emergency / Resuscitation"},
                {"normal_lab_values.md", "Laboratory"}
        };

        for (String[] pair : assetNotes) {
            String filename = pair[0];
            String category = pair[1];
            try {
                String content = readAssetText("notes/" + filename);
                String fallback = capitalizeWords(filename.replace(".md", "").replace('_', ' '));
                String title = extractTitle(content, fallback);
                long now = System.currentTimeMillis();

                ContentValues values = new ContentValues();
                values.put(COL_NOTEBOOK_ID, NOTEBOOK_ID_CLINICAL_GUIDES);
                values.put(COL_TITLE, title);
                values.put(COL_CONTENT, content);
                values.put(COL_CATEGORY, category);
                values.put(COL_IS_PINNED, 0);
                values.put(COL_IS_BUILT_IN, 1);
                values.put(COL_CREATED_AT, now);
                values.put(COL_UPDATED_AT, now);
                db.insert(TABLE_NOTES, null, values);
            } catch (Exception ignored) {
            }
        }
    }

    private String readAssetText(String path) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(context.getAssets().open(path), StandardCharsets.UTF_8))) {
            String line;
            boolean first = true;
            while ((line = reader.readLine()) != null) {
                if (!first) sb.append('\n');
                sb.append(line);
                first = false;
            }
        }
        return sb.toString();
    }

    public List<NotebookEntity> getAllNotebooksWithCounts() {
        List<NotebookEntity> list = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        String query = "SELECT nb." + COL_NB_ID + ", nb." + COL_NB_NAME + ", nb." + COL_NB_ICON + ", nb." + COL_NB_IS_BUILT_IN + ", "
                + "nb." + COL_NB_CREATED_AT + ", nb." + COL_NB_UPDATED_AT + ", COUNT(n." + COL_ID + ") as note_count "
                + "FROM " + TABLE_NOTEBOOKS + " nb "
                + "LEFT JOIN " + TABLE_NOTES + " n ON nb." + COL_NB_ID + " = n." + COL_NOTEBOOK_ID + " "
                + "GROUP BY nb." + COL_NB_ID + " "
                + "ORDER BY nb." + COL_NB_IS_BUILT_IN + " DESC, nb." + COL_NB_ID + " ASC";

        try (Cursor cursor = db.rawQuery(query, null)) {
            while (cursor.moveToNext()) {
                list.add(new NotebookEntity(
                        cursor.getLong(0),
                        cursor.getString(1),
                        cursor.getString(2),
                        cursor.getInt(3) == 1,
                        cursor.getInt(6),
                        cursor.getLong(4),
                        cursor.getLong(5)
                ));
            }
        }
        return list;
    }

    public NotebookEntity getNotebookById(long id) {
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor cursor = db.query(
                TABLE_NOTEBOOKS,
                null,
                COL_NB_ID + " = ?",
                new String[]{String.valueOf(id)},
                null, null, null)) {
            if (cursor.moveToFirst()) {
                return new NotebookEntity(
                        cursor.getLong(cursor.getColumnIndexOrThrow(COL_NB_ID)),
                        cursor.getString(cursor.getColumnIndexOrThrow(COL_NB_NAME)),
                        cursor.getString(cursor.getColumnIndexOrThrow(COL_NB_ICON)),
                        cursor.getInt(cursor.getColumnIndexOrThrow(COL_NB_IS_BUILT_IN)) == 1,
                        0,
                        cursor.getLong(cursor.getColumnIndexOrThrow(COL_NB_CREATED_AT)),
                        cursor.getLong(cursor.getColumnIndexOrThrow(COL_NB_UPDATED_AT))
                );
            }
        }
        return null;
    }

    public long insertNotebook(String name, String icon) {
        SQLiteDatabase db = getWritableDatabase();
        long now = System.currentTimeMillis();
        ContentValues values = new ContentValues();
        values.put(COL_NB_NAME, name.trim());
        values.put(COL_NB_ICON, icon);
        values.put(COL_NB_IS_BUILT_IN, 0);
        values.put(COL_NB_CREATED_AT, now);
        values.put(COL_NB_UPDATED_AT, now);
        return db.insert(TABLE_NOTEBOOKS, null, values);
    }

    public boolean renameNotebook(long id, String newName) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues values = new ContentValues();
        values.put(COL_NB_NAME, newName.trim());
        values.put(COL_NB_UPDATED_AT, System.currentTimeMillis());
        int rows = db.update(TABLE_NOTEBOOKS, values, COL_NB_ID + " = ?", new String[]{String.valueOf(id)});
        return rows > 0;
    }

    public boolean deleteNotebook(long id, boolean moveToGeneral) {
        if (id == NOTEBOOK_ID_CLINICAL_GUIDES) return false;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            if (moveToGeneral) {
                ContentValues cv = new ContentValues();
                cv.put(COL_NOTEBOOK_ID, NOTEBOOK_ID_GENERAL);
                db.update(TABLE_NOTES, cv, COL_NOTEBOOK_ID + " = ?", new String[]{String.valueOf(id)});
            } else {
                db.delete(TABLE_NOTES, COL_NOTEBOOK_ID + " = ?", new String[]{String.valueOf(id)});
            }
            db.delete(TABLE_NOTEBOOKS, COL_NB_ID + " = ?", new String[]{String.valueOf(id)});
            db.setTransactionSuccessful();
            return true;
        } finally {
            db.endTransaction();
        }
    }

    public List<NoteEntity> getNotesInNotebook(long notebookId, String query) {
        List<NoteEntity> list = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        String trimmed = query == null ? "" : query.trim();
        Cursor cursor;
        if (trimmed.isEmpty()) {
            cursor = db.query(
                    TABLE_NOTES,
                    null,
                    COL_NOTEBOOK_ID + " = ?",
                    new String[]{String.valueOf(notebookId)},
                    null, null,
                    COL_IS_PINNED + " DESC, " + COL_IS_BUILT_IN + " ASC, " + COL_UPDATED_AT + " DESC"
            );
        } else {
            String wildcard = "%" + trimmed + "%";
            cursor = db.query(
                    TABLE_NOTES,
                    null,
                    COL_NOTEBOOK_ID + " = ? AND (" + COL_TITLE + " LIKE ? OR " + COL_CONTENT + " LIKE ? OR " + COL_CATEGORY + " LIKE ?)",
                    new String[]{String.valueOf(notebookId), wildcard, wildcard, wildcard},
                    null, null,
                    COL_IS_PINNED + " DESC, " + COL_IS_BUILT_IN + " ASC, " + COL_UPDATED_AT + " DESC"
            );
        }
        try (Cursor c = cursor) {
            while (c.moveToNext()) {
                list.add(cursorToNote(c));
            }
        }
        return list;
    }

    public List<SearchResultNote> smartSearch(String rawQuery) {
        String query = rawQuery == null ? "" : rawQuery.trim();
        List<SearchResultNote> list = new ArrayList<>();
        if (query.isEmpty()) return list;

        SQLiteDatabase db = getReadableDatabase();
        String wildcard = "%" + query + "%";
        String sql = "SELECT n." + COL_ID + ", n." + COL_NOTEBOOK_ID + ", n." + COL_TITLE + ", n." + COL_CONTENT + ", n." + COL_CATEGORY + ", "
                + "n." + COL_IS_PINNED + ", n." + COL_IS_BUILT_IN + ", n." + COL_CREATED_AT + ", n." + COL_UPDATED_AT + ", "
                + "COALESCE(nb." + COL_NB_NAME + ", 'General') as notebook_name "
                + "FROM " + TABLE_NOTES + " n "
                + "LEFT JOIN " + TABLE_NOTEBOOKS + " nb ON n." + COL_NOTEBOOK_ID + " = nb." + COL_NB_ID + " "
                + "WHERE n." + COL_TITLE + " LIKE ? OR n." + COL_CONTENT + " LIKE ? OR n." + COL_CATEGORY + " LIKE ? OR nb." + COL_NB_NAME + " LIKE ? "
                + "ORDER BY CASE WHEN n." + COL_TITLE + " LIKE ? THEN 0 ELSE 1 END, "
                + "n." + COL_IS_PINNED + " DESC, n." + COL_UPDATED_AT + " DESC";

        String lowerQuery = query.toLowerCase(Locale.ROOT);
        try (Cursor cursor = db.rawQuery(sql, new String[]{wildcard, wildcard, wildcard, wildcard, wildcard})) {
            while (cursor.moveToNext()) {
                NoteEntity note = new NoteEntity(
                        cursor.getLong(0),
                        cursor.getString(2),
                        cursor.getString(3),
                        cursor.getString(4),
                        cursor.getLong(1),
                        cursor.getInt(5) == 1,
                        cursor.getInt(6) == 1,
                        cursor.getLong(7),
                        cursor.getLong(8)
                );
                String notebookName = cursor.getString(9);
                boolean matchedInTitle = note.title.toLowerCase(Locale.ROOT).contains(lowerQuery);
                String snippet = buildSnippet(note.content, query);
                list.add(new SearchResultNote(note, notebookName, snippet, matchedInTitle));
            }
        }
        return list;
    }

    private String buildSnippet(String content, String query) {
        int index = content.toLowerCase(Locale.ROOT).indexOf(query.toLowerCase(Locale.ROOT));
        if (index == -1) {
            String[] lines = content.split("\n");
            for (String line : lines) {
                String trimmed = line.trim();
                if (!trimmed.isEmpty() && !trimmed.startsWith("#")) {
                    return trimmed.length() > 80 ? trimmed.substring(0, 80) + "..." : trimmed;
                }
            }
            return "";
        }
        int start = Math.max(0, index - 30);
        int end = Math.min(content.length(), index + query.length() + 40);
        String prefix = start > 0 ? "..." : "";
        String suffix = end < content.length() ? "..." : "";
        return prefix + content.substring(start, end).replace('\n', ' ').trim() + suffix;
    }

    public boolean moveNoteToNotebook(long noteId, long targetNotebookId) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues values = new ContentValues();
        values.put(COL_NOTEBOOK_ID, targetNotebookId);
        values.put(COL_UPDATED_AT, System.currentTimeMillis());
        int rows = db.update(TABLE_NOTES, values, COL_ID + " = ?", new String[]{String.valueOf(noteId)});
        return rows > 0;
    }

    public List<NoteEntity> getAllNotes() {
        List<NoteEntity> list = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor cursor = db.query(
                TABLE_NOTES, null, null, null, null, null,
                COL_IS_PINNED + " DESC, " + COL_IS_BUILT_IN + " ASC, " + COL_UPDATED_AT + " DESC")) {
            while (cursor.moveToNext()) {
                list.add(cursorToNote(cursor));
            }
        }
        return list;
    }

    public NoteEntity getNoteById(long id) {
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor cursor = db.query(
                TABLE_NOTES, null, COL_ID + " = ?", new String[]{String.valueOf(id)}, null, null, null)) {
            if (cursor.moveToFirst()) {
                return cursorToNote(cursor);
            }
        }
        return null;
    }

    public long insertNote(NoteEntity note) {
        SQLiteDatabase db = getWritableDatabase();
        long now = System.currentTimeMillis();
        ContentValues values = new ContentValues();
        values.put(COL_NOTEBOOK_ID, note.notebookId);
        values.put(COL_TITLE, note.title);
        values.put(COL_CONTENT, note.content);
        values.put(COL_CATEGORY, note.category);
        values.put(COL_IS_PINNED, note.isPinned ? 1 : 0);
        values.put(COL_IS_BUILT_IN, note.isBuiltIn ? 1 : 0);
        values.put(COL_CREATED_AT, now);
        values.put(COL_UPDATED_AT, now);
        return db.insert(TABLE_NOTES, null, values);
    }

    public boolean updateNote(NoteEntity note) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues values = new ContentValues();
        values.put(COL_NOTEBOOK_ID, note.notebookId);
        values.put(COL_TITLE, note.title);
        values.put(COL_CONTENT, note.content);
        values.put(COL_CATEGORY, note.category);
        values.put(COL_IS_PINNED, note.isPinned ? 1 : 0);
        values.put(COL_UPDATED_AT, System.currentTimeMillis());
        int rows = db.update(TABLE_NOTES, values, COL_ID + " = ?", new String[]{String.valueOf(note.id)});
        return rows > 0;
    }

    public boolean togglePin(long id, boolean isPinned) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues values = new ContentValues();
        values.put(COL_IS_PINNED, isPinned ? 1 : 0);
        int rows = db.update(TABLE_NOTES, values, COL_ID + " = ?", new String[]{String.valueOf(id)});
        return rows > 0;
    }

    public boolean deleteNote(long id) {
        SQLiteDatabase db = getWritableDatabase();
        int rows = db.delete(TABLE_NOTES, COL_ID + " = ? AND " + COL_IS_BUILT_IN + " = 0", new String[]{String.valueOf(id)});
        return rows > 0;
    }

    public boolean resetBuiltInNote(long id) {
        NoteEntity existing = getNoteById(id);
        if (existing == null || !existing.isBuiltIn) return false;

        String[] assetNotes = {
                "rabies_pep_protocol.md",
                "pregnancy_reference.md",
                "emergency_drugs.md",
                "normal_lab_values.md"
        };
        for (String filename : assetNotes) {
            try {
                String content = readAssetText("notes/" + filename);
                String baseName = filename.replace(".md", "").replace('_', ' ');
                String title = extractTitle(content, capitalizeWords(baseName));
                if (title.equalsIgnoreCase(existing.title)
                        || existing.title.toLowerCase(Locale.ROOT).contains(baseName.toLowerCase(Locale.ROOT))) {
                    existing.title = title;
                    existing.content = content;
                    existing.updatedAt = System.currentTimeMillis();
                    return updateNote(existing);
                }
            } catch (Exception ignored) {
            }
        }
        return false;
    }

    private NoteEntity cursorToNote(Cursor cursor) {
        int nbIdIndex = cursor.getColumnIndex(COL_NOTEBOOK_ID);
        long notebookId = (nbIdIndex != -1 && !cursor.isNull(nbIdIndex))
                ? cursor.getLong(nbIdIndex)
                : NOTEBOOK_ID_GENERAL;

        return new NoteEntity(
                cursor.getLong(cursor.getColumnIndexOrThrow(COL_ID)),
                cursor.getString(cursor.getColumnIndexOrThrow(COL_TITLE)),
                cursor.getString(cursor.getColumnIndexOrThrow(COL_CONTENT)),
                cursor.getString(cursor.getColumnIndexOrThrow(COL_CATEGORY)),
                notebookId,
                cursor.getInt(cursor.getColumnIndexOrThrow(COL_IS_PINNED)) == 1,
                cursor.getInt(cursor.getColumnIndexOrThrow(COL_IS_BUILT_IN)) == 1,
                cursor.getLong(cursor.getColumnIndexOrThrow(COL_CREATED_AT)),
                cursor.getLong(cursor.getColumnIndexOrThrow(COL_UPDATED_AT))
        );
    }

    private String extractTitle(String content, String fallback) {
        for (String line : content.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("# ")) {
                return trimmed.substring(2).trim();
            }
        }
        return fallback;
    }

    private String capitalizeWords(String input) {
        String[] parts = input.split(" ");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            String part = parts[i];
            if (!part.isEmpty()) {
                if (sb.length() > 0) sb.append(' ');
                sb.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
            }
        }
        return sb.toString();
    }
}
