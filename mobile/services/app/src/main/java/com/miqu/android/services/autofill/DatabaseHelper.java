package com.miqu.android.services.autofill;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class DatabaseHelper extends SQLiteOpenHelper {
    private static final String DATABASE_NAME = "autofill.db";
    private static final int DATABASE_VERSION = 3;

    private static final String TABLE_CREDENTIALS = "credentials";

    public static class Credential {
        public final long id;
        public final String name;
        public final String target;
        public final String username;
        public final String password;

        public Credential(long id, String name, String target, String username, String password) {
            this.id = id;
            this.name = name;
            this.target = target;
            this.username = username;
            this.password = password;
        }
    }

    public DatabaseHelper(Context context) {
        super(context, DATABASE_NAME, null, DATABASE_VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE " + TABLE_CREDENTIALS + " ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "name TEXT, "
                + "url TEXT NOT NULL, "
                + "username TEXT, "
                + "password TEXT NOT NULL)");
        db.execSQL("CREATE INDEX idx_credentials_url ON " + TABLE_CREDENTIALS + "(url)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        db.execSQL("DROP TABLE IF EXISTS credit_cards");
        db.execSQL("DROP TABLE IF EXISTS " + TABLE_CREDENTIALS);
        onCreate(db);
    }

    public void addNewPassword(String name, String urlOrPackage, String username, String password) {
        if (urlOrPackage == null || urlOrPackage.trim().isEmpty()) {
            return;
        }
        String safeUsername = username == null ? "" : username.trim();
        String safePassword = password == null ? "" : password;
        if (safeUsername.isEmpty() && safePassword.isEmpty()) {
            return;
        }
        String normalizedTarget = normalizeTarget(urlOrPackage);
        String safeName = (name == null || name.trim().isEmpty()) ? normalizedTarget : name.trim();

        SQLiteDatabase db = this.getWritableDatabase();
        ContentValues values = new ContentValues();
        values.put("name", safeName);
        values.put("url", normalizedTarget);
        values.put("username", safeUsername);
        values.put("password", safePassword);

        int updated = db.update(
                TABLE_CREDENTIALS,
                values,
                "url = ? AND username = ?",
                new String[]{normalizedTarget, safeUsername}
        );
        if (updated == 0) {
            db.insert(TABLE_CREDENTIALS, null, values);
        }
    }

    public List<Credential> getCredentials(String target) {
        List<Credential> credentials = new ArrayList<>();
        if (target == null || target.trim().isEmpty()) {
            return credentials;
        }
        String normalized = normalizeTarget(target);
        SQLiteDatabase db = this.getReadableDatabase();
        try (Cursor cursor = db.rawQuery(
                "SELECT id, name, url, username, password FROM " + TABLE_CREDENTIALS + " WHERE url = ?",
                new String[]{normalized})) {
            while (cursor.moveToNext()) {
                credentials.add(new Credential(
                        cursor.getLong(0),
                        cursor.getString(1),
                        cursor.getString(2),
                        cursor.getString(3),
                        cursor.getString(4)
                ));
            }
        }
        return credentials;
    }

    public List<Credential> getAllCredentialItems() {
        List<Credential> items = new ArrayList<>();
        SQLiteDatabase db = this.getReadableDatabase();
        try (Cursor cursor = db.rawQuery(
                "SELECT id, name, url, username, password FROM " + TABLE_CREDENTIALS + " ORDER BY id DESC",
                null)) {
            while (cursor.moveToNext()) {
                items.add(new Credential(
                        cursor.getLong(0),
                        cursor.getString(1),
                        cursor.getString(2),
                        cursor.getString(3),
                        cursor.getString(4)
                ));
            }
        }
        return items;
    }

    public int getCredentialCount() {
        SQLiteDatabase db = this.getReadableDatabase();
        try (Cursor cursor = db.rawQuery("SELECT COUNT(*) FROM " + TABLE_CREDENTIALS, null)) {
            if (cursor.moveToFirst()) {
                return cursor.getInt(0);
            }
        }
        return 0;
    }

    public List<String> getAllCredentials() {
        List<String> credentialsList = new ArrayList<>();
        SQLiteDatabase db = this.getReadableDatabase();
        try (Cursor cursor = db.rawQuery(
                "SELECT name, url, username FROM " + TABLE_CREDENTIALS + " ORDER BY id DESC",
                null)) {
            while (cursor.moveToNext()) {
                String name = cursor.getString(0);
                String url = cursor.getString(1);
                String username = cursor.getString(2);
                credentialsList.add(name + " (" + url + ") — " + (username == null || username.isEmpty() ? "(no username)" : username));
            }
        }
        return credentialsList;
    }

    public void updateCredential(long id, String name, String urlOrPackage, String username, String password) {
        if (urlOrPackage == null || urlOrPackage.trim().isEmpty()) {
            return;
        }
        String safeUsername = username == null ? "" : username.trim();
        String safePassword = password == null ? "" : password;
        if (safeUsername.isEmpty() && safePassword.isEmpty()) {
            return;
        }
        String normalizedTarget = normalizeTarget(urlOrPackage);
        String safeName = (name == null || name.trim().isEmpty()) ? normalizedTarget : name.trim();

        SQLiteDatabase db = this.getWritableDatabase();
        ContentValues values = new ContentValues();
        values.put("name", safeName);
        values.put("url", normalizedTarget);
        values.put("username", safeUsername);
        values.put("password", safePassword);
        db.update(TABLE_CREDENTIALS, values, "id = ?", new String[]{String.valueOf(id)});
    }

    public void deleteCredential(long id) {
        SQLiteDatabase db = this.getWritableDatabase();
        db.delete(TABLE_CREDENTIALS, "id = ?", new String[]{String.valueOf(id)});
    }

    public static String normalizeTarget(String raw) {
        String value = raw.trim().toLowerCase(Locale.ROOT);
        if (value.startsWith("https://")) {
            value = value.substring("https://".length());
        } else if (value.startsWith("http://")) {
            value = value.substring("http://".length());
        }
        int slash = value.indexOf('/');
        if (slash > 0) {
            value = value.substring(0, slash);
        }
        if (value.startsWith("www.")) {
            value = value.substring(4);
        }
        return value;
    }
}
