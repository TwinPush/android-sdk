package com.twincoders.twinpush.sdk;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteDatabaseCorruptException;
import android.database.sqlite.SQLiteException;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class TwinPushPreferences implements Closeable {
    private static final String KEY_ALIAS = "com.twincoders.twinpush.preferences.v1";
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private final SQLiteDatabase db;
    private final SecretKey key;

    private TwinPushPreferences(SQLiteDatabase db, SecretKey key) {
        this.db = db;
        this.key = key;
    }

    static TwinPushPreferences open(Context context) {
        // Keystore keys do not travel with app backups. Keep their ciphertext on this installation.
        File file = new File(context.getNoBackupFilesDir(), "twinpush-preferences.db");
        SQLiteDatabase db = SQLiteDatabase.openDatabase(file.getPath(), null,
                SQLiteDatabase.CREATE_IF_NECESSARY, damaged -> {
                    throw new SQLiteDatabaseCorruptException("Damaged TwinPush preferences");
                });
        try {
            PreferenceMigration migration = new PreferenceMigration(context);
            TwinPushPreferences preferences;
            // Serialize key generation and migration across app processes.
            db.beginTransaction();
            try {
                int version = db.getVersion();
                if (version > 1) throw new IllegalStateException("Unsupported TwinPush preferences version");
                preferences = new TwinPushPreferences(db, loadKey(version == 0));
                if (version == 0) {
                    db.execSQL("CREATE TABLE preferences (name TEXT PRIMARY KEY NOT NULL, value BLOB NOT NULL)");
                    db.setVersion(1);
                }
                migration.migrateInto(preferences, version == 0);
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
            // A restart after commit can finish cleanup without importing stale values again.
            migration.clearAfterCommit();
            return preferences;
        } catch (GeneralSecurityException | IOException | SQLiteException e) {
            db.close();
            throw new IllegalStateException("Cannot open TwinPush preferences", e);
        } catch (RuntimeException e) {
            db.close();
            throw e;
        }
    }

    private static SecretKey loadKey(boolean canCreate) throws GeneralSecurityException, IOException {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        SecretKey existing = (SecretKey) store.getKey(KEY_ALIAS, null);
        if (existing != null) return existing;
        if (!canCreate) throw new GeneralSecurityException("Missing TwinPush preferences key");
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build());
        return generator.generateKey();
    }

    // Use the legacy name hash so even older, unrecognized preference names can be migrated.
    static String digest(String value) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return Base64.encodeToString(hash, Base64.NO_WRAP);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    String getString(String name, String fallback) {
        return read(digest(name), fallback);
    }

    void importMissing(Map<String, String> entries) {
        for (Map.Entry<String, String> entry : entries.entrySet()) {
            if (read(entry.getKey(), null) != null) continue;
            write(entry.getKey(), entry.getValue());
            if (!entry.getValue().equals(read(entry.getKey(), null))) {
                throw new IllegalStateException("Cannot verify migrated TwinPush preference");
            }
        }
    }

    private String read(String name, String fallback) {
        try (Cursor row = db.rawQuery("SELECT value FROM preferences WHERE name = ?", new String[]{name})) {
            if (!row.moveToFirst()) return fallback;
            byte[] bytes = row.getBlob(0);
            if (bytes.length < IV_BYTES + TAG_BITS / 8) throw new GeneralSecurityException("Truncated value");
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, bytes, 0, IV_BYTES));
            cipher.updateAAD(name.getBytes(StandardCharsets.UTF_8));
            return new String(cipher.doFinal(bytes, IV_BYTES, bytes.length - IV_BYTES), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Cannot authenticate TwinPush preference", e);
        }
    }

    void put(String name, Object value) {
        write(digest(name), value == null ? null : value.toString());
    }

    void putAll(ContentValues values) {
        db.beginTransaction();
        try {
            for (Map.Entry<String, Object> entry : values.valueSet()) {
                put(entry.getKey(), entry.getValue());
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    private void write(String name, String value) {
        if (value == null) {
            db.delete("preferences", "name = ?", new String[]{name});
            return;
        }
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key);
            cipher.updateAAD(name.getBytes(StandardCharsets.UTF_8));
            byte[] encrypted = cipher.doFinal(value.getBytes(StandardCharsets.UTF_8));
            byte[] iv = cipher.getIV();
            if (iv.length != IV_BYTES) throw new GeneralSecurityException("Unexpected GCM IV length");
            byte[] bytes = Arrays.copyOf(iv, iv.length + encrypted.length);
            System.arraycopy(encrypted, 0, bytes, iv.length, encrypted.length);
            db.execSQL("INSERT OR REPLACE INTO preferences (name, value) VALUES (?, ?)", new Object[]{name, bytes});
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Cannot encrypt TwinPush preference", e);
        }
    }

    int getInt(String name, int fallback) {
        String value = getString(name, null);
        return value == null ? fallback : Integer.parseInt(value);
    }

    long getLong(String name, long fallback) {
        String value = getString(name, null);
        return value == null ? fallback : Long.parseLong(value);
    }

    float getFloat(String name, float fallback) {
        String value = getString(name, null);
        return value == null ? fallback : Float.parseFloat(value);
    }

    boolean getBoolean(String name, boolean fallback) {
        String value = getString(name, null);
        return value == null ? fallback : Boolean.parseBoolean(value);
    }

    @Override public void close() {
        db.close();
    }
}
