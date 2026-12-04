package com.twincoders.twinpush.sdk;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.database.sqlite.SQLiteDatabase;
import android.util.Base64;
import androidx.test.platform.app.InstrumentationRegistry;
import com.twincoders.twinpush.sdk.entities.Platform;
import com.twincoders.twinpush.sdk.entities.RegistrationInfo;
import com.twincoders.twinpush.sdk.entities.TwinPushOptions;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.UUID;

import static org.junit.Assert.*;

public class PreferencesMigrationTest {
    private Context context;
    private SharedPreferences legacy;

    @Before public void createStorage() {
        Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        String prefix = UUID.randomUUID().toString();
        context = new ContextWrapper(target) {
            @Override public Context getApplicationContext() {
                return this;
            }

            @Override public File getNoBackupFilesDir() {
                File dir = new File(target.getNoBackupFilesDir(), prefix);
                if (!dir.isDirectory()) assertTrue(dir.mkdir());
                return dir;
            }

            @Override public SharedPreferences getSharedPreferences(String name, int mode) {
                return target.getSharedPreferences(prefix + name, mode);
            }
        };
        legacy = context.getSharedPreferences("TwinPushPrefsSec", Context.MODE_PRIVATE);
    }

    private void seedLegacy() throws Exception {
        // Captured from SecurePreferences 0.1.7 on Android, with synthetic keys and data.
        try (BufferedReader input = new BufferedReader(new InputStreamReader(
                context.getAssets().open("legacy-preferences.json"), StandardCharsets.UTF_8))) {
            StringBuilder json = new StringBuilder();
            String line;
            while ((line = input.readLine()) != null) json.append(line);
            JSONObject fixture = new JSONObject(json.toString());
            SharedPreferences.Editor editor = legacy.edit();
            for (Iterator<String> it = fixture.keys(); it.hasNext();) {
                String name = it.next();
                editor.putString(name, fixture.getString(name));
            }
            assertTrue(editor.commit());
        }
    }

    @Test public void migratesOriginalFormatAndSurvivesReopening() throws Exception {
        seedLegacy();
        try (TwinPushPreferences store = TwinPushPreferences.open(context)) {
            assertEquals("device-before-update", store.getString("DEVICE_ID", null));
            assertEquals("Álex de prueba", store.getString("DEVICE_ALIAS", null));
            assertEquals(TwinPushPreferences.digest("old-registration-data"), store.getString("REGISTRATION_HASH", null));
            assertEquals("", store.getString("FUTURE_SETTING", null));
            assertTrue(store.getBoolean("PUSH_ACK_ENABLED", false));
            assertEquals(42.25f, store.getFloat("LOCATION_LATITUDE", 0), 0);
            assertEquals(1760000000000L, store.getLong("LOCATION_TIME", 0));
            assertEquals(1, store.getInt("REGISTRATION_MODE", 0));
            assertTrue(legacy.getAll().isEmpty());
            store.put("DEVICE_ID", "updated-id");
        }
        // Simulate process death after committing GCM but before clearing the old store.
        seedLegacy();
        try (TwinPushPreferences store = TwinPushPreferences.open(context)) {
            assertEquals("updated-id", store.getString("DEVICE_ID", null));
            assertEquals("Álex de prueba", store.getString("DEVICE_ALIAS", null));
            assertTrue(legacy.getAll().isEmpty());
        }
    }

    @Test public void authenticationFailurePreservesSourceAndCanRetry() throws Exception {
        seedLegacy();
        String name = TwinPushPreferences.digest("DEVICE_ID");
        String original = legacy.getString(name, null);
        String[] parts = original.split(":");
        parts[1] = (parts[1].startsWith("A") ? "B" : "A") + parts[1].substring(1);
        assertTrue(legacy.edit().putString(name, android.text.TextUtils.join(":", parts)).commit());
        try {
            TwinPushPreferences.open(context).close();
            fail("Invalid MAC accepted");
        } catch (IllegalStateException expected) {
            assertFalse(legacy.getAll().isEmpty());
        }
        assertTrue(legacy.edit().putString(name, original).commit());
        try (TwinPushPreferences store = TwinPushPreferences.open(context)) {
            assertEquals("device-before-update", store.getString("DEVICE_ID", null));
        }
    }

    @Test public void plainPreferencesPreservePrecedenceAndTypes() throws Exception {
        seedLegacy();
        SharedPreferences plain = context.getSharedPreferences("TwinPushPrefs", Context.MODE_PRIVATE);
        assertTrue(plain.edit().putString("DEVICE_ID", "plain-id").putInt("DISTANCE", 33).commit());
        try (TwinPushPreferences store = TwinPushPreferences.open(context)) {
            assertEquals("plain-id", store.getString("DEVICE_ID", null));
            assertEquals(33, store.getInt("DISTANCE", 0));
            assertTrue(plain.getAll().isEmpty());
        }
    }

    @Test public void truncatedValueCannotBeMistakenForAKeyPair() throws Exception {
        seedLegacy();
        String name = TwinPushPreferences.digest("DEVICE_ID");
        String value = legacy.getString(name, null);
        String truncated = value.substring(0, value.lastIndexOf(':'));
        assertTrue(legacy.edit().putString(name, truncated).commit());
        try {
            TwinPushPreferences.open(context).close();
            fail("Truncated ciphertext accepted");
        } catch (IllegalStateException expected) {
            assertEquals(truncated, legacy.getString(name, null));
        }
    }

    @Test public void acceptsUnusedKeyFromAnEarlierOsVersion() throws Exception {
        seedLegacy();
        String retiredPair = Base64.encodeToString(new byte[16], Base64.NO_WRAP)
                + ":" + Base64.encodeToString(new byte[32], Base64.NO_WRAP);
        assertTrue(legacy.edit().putString(TwinPushPreferences.digest("retired key"), retiredPair).commit());
        try (TwinPushPreferences store = TwinPushPreferences.open(context)) {
            assertEquals("device-before-update", store.getString("DEVICE_ID", null));
            assertTrue(legacy.getAll().isEmpty());
        }
    }

    @Test public void sdkPreservesRegistrationAcrossSetupAndUsesTheRegisteredAlias() throws Exception {
        seedLegacy();
        DefaultTwinPushSDK sdk = new DefaultTwinPushSDK(context);
        TwinPushOptions options = new TwinPushOptions();
        options.twinPushAppId = "test-app";
        options.twinPushApiKey = "test-token";
        options.subdomain = "test";
        assertTrue(sdk.setup(options));
        assertTrue(sdk.isDeviceRegistered());
        assertEquals("device-before-update", sdk.getDeviceId());
        assertEquals("Álex de prueba", sdk.getDeviceAlias());
        RegistrationInfo info = RegistrationInfo.fromContext(context, Platform.ANDROID, "udid", "updated alias", "token");
        sdk.onRegistrationSuccess("updated-id", info);
        assertEquals("updated alias", sdk.getDeviceAlias());
        assertEquals("updated-id", sdk.getDeviceId());
        sdk.unregister();
        assertFalse(sdk.isDeviceRegistered());
        assertNull(sdk.getDeviceAlias());
    }

    @Test public void freshInstallAuthenticatesValueAndPreferenceName() {
        try (TwinPushPreferences store = TwinPushPreferences.open(context)) {
            assertNull(store.getString("DEVICE_ID", null));
            store.put("DEVICE_ID", "device");
            store.put("DEVICE_ALIAS", "alias");
            store.put("OPTION", true);
            store.put("OPTION", null);
            assertFalse(store.getBoolean("OPTION", false));
            try (SQLiteDatabase db = SQLiteDatabase.openDatabase(
                    new File(context.getNoBackupFilesDir(), "twinpush-preferences.db").getPath(),
                    null, SQLiteDatabase.OPEN_READWRITE)) {
                db.execSQL("UPDATE preferences SET value = (SELECT value FROM preferences WHERE name = ?) WHERE name = ?",
                        new Object[]{TwinPushPreferences.digest("DEVICE_ALIAS"), TwinPushPreferences.digest("DEVICE_ID")});
            }
            try {
                store.getString("DEVICE_ID", null);
                fail("Swapped ciphertext accepted");
            } catch (IllegalStateException expected) {
                assertEquals("alias", store.getString("DEVICE_ALIAS", null));
            }
        }
    }
}
