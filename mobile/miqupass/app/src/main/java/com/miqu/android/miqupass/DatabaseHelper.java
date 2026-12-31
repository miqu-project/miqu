package com.miqu.android.miqupass;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.util.Log;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

public class DatabaseHelper extends SQLiteOpenHelper {
    private static final String TAG = "MiquPassDB";
    private static final String DATABASE_NAME = "autofill.db";
    private static final int DATABASE_VERSION = 3;

    private static final String TABLE_CREDENTIALS = "credentials";
    private static final String KEY_ALIAS = "miqupass_vault_aes_v1";
    private static final String ENC_PREFIX = "enc:v1:";
    private static final int GCM_IV_LEN = 12;
    private static final int GCM_TAG_BITS = 128;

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
        db.execSQL("CREATE TABLE IF NOT EXISTS " + TABLE_CREDENTIALS + " ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "name TEXT, "
                + "url TEXT NOT NULL, "
                + "username TEXT, "
                + "password TEXT NOT NULL)");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_credentials_url ON " + TABLE_CREDENTIALS + "(url)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // Non-destructive migration: preserve existing user credentials across schema upgrades.
        db.execSQL("DROP TABLE IF EXISTS credit_cards");
        onCreate(db);
    }

    private static synchronized SecretKey getOrCreateVaultKey() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        KeyStore.Entry entry = ks.getEntry(KEY_ALIAS, null);
        if (entry instanceof KeyStore.SecretKeyEntry) {
            return ((KeyStore.SecretKeyEntry) entry).getSecretKey();
        }
        KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build();
        kg.init(spec);
        return kg.generateKey();
    }

    private static String encryptSecret(String plaintext) {
        if (plaintext == null || plaintext.isEmpty()) {
            return "";
        }
        if (plaintext.startsWith(ENC_PREFIX)) {
            return plaintext;
        }
        try {
            SecretKey key = getOrCreateVaultKey();
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key);
            byte[] iv = cipher.getIV();
            byte[] ct = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] combined = new byte[iv.length + ct.length];
            System.arraycopy(iv, 0, combined, 0, iv.length);
            System.arraycopy(ct, 0, combined, iv.length, ct.length);
            return ENC_PREFIX + Base64.encodeToString(combined, Base64.NO_WRAP);
        } catch (Exception e) {
            Log.e(TAG, "Failed to encrypt credential secret with AndroidKeyStore", e);
            throw new IllegalStateException("Vault encryption unavailable", e);
        }
    }

    private static String decryptSecret(String stored) {
        if (stored == null || stored.isEmpty()) {
            return "";
        }
        if (!stored.startsWith(ENC_PREFIX)) {
            // Legacy plaintext row — caller may migrate it lazily to enc:v1:.
            return stored;
        }
        try {
            byte[] combined = Base64.decode(stored.substring(ENC_PREFIX.length()), Base64.NO_WRAP);
            if (combined.length <= GCM_IV_LEN) {
                return "";
            }
            SecretKey key = getOrCreateVaultKey();
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, combined, 0, GCM_IV_LEN));
            byte[] plain = cipher.doFinal(combined, GCM_IV_LEN, combined.length - GCM_IV_LEN);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (Exception e) {
            Log.e(TAG, "Failed to decrypt credential secret", e);
            return "";
        }
    }

    private void migratePlaintextRowIfNeeded(SQLiteDatabase db, long id, String stored, String decrypted) {
        if (stored == null || stored.isEmpty() || stored.startsWith(ENC_PREFIX)) {
            return;
        }
        if (db.isReadOnly()) {
            return;
        }
        try {
            ContentValues cv = new ContentValues();
            cv.put("password", encryptSecret(decrypted));
            db.update(TABLE_CREDENTIALS, cv, "id = ?", new String[]{String.valueOf(id)});
        } catch (Exception e) {
            Log.w(TAG, "Deferred migration for credential id=" + id, e);
        }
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
        values.put("password", encryptSecret(safePassword));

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
        SQLiteDatabase db = this.getWritableDatabase();
        try (Cursor cursor = db.rawQuery(
                "SELECT id, name, url, username, password FROM " + TABLE_CREDENTIALS + " WHERE url = ?",
                new String[]{normalized})) {
            while (cursor.moveToNext()) {
                long id = cursor.getLong(0);
                String stored = cursor.getString(4);
                String plain = decryptSecret(stored);
                migratePlaintextRowIfNeeded(db, id, stored, plain);
                credentials.add(new Credential(
                        id,
                        cursor.getString(1),
                        cursor.getString(2),
                        cursor.getString(3),
                        plain
                ));
            }
        }
        return credentials;
    }

    public List<Credential> getAllCredentialItems() {
        List<Credential> items = new ArrayList<>();
        SQLiteDatabase db = this.getWritableDatabase();
        try (Cursor cursor = db.rawQuery(
                "SELECT id, name, url, username, password FROM " + TABLE_CREDENTIALS + " ORDER BY id DESC",
                null)) {
            while (cursor.moveToNext()) {
                long id = cursor.getLong(0);
                String stored = cursor.getString(4);
                String plain = decryptSecret(stored);
                migratePlaintextRowIfNeeded(db, id, stored, plain);
                items.add(new Credential(
                        id,
                        cursor.getString(1),
                        cursor.getString(2),
                        cursor.getString(3),
                        plain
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
        values.put("password", encryptSecret(safePassword));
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
