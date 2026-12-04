package com.twincoders.twinpush.sdk;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import org.junit.Test;

import java.io.File;

import static org.junit.Assert.*;

public class TwinPushPreferencesTest {
    private final Context context = new PreferencesTestContext();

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
