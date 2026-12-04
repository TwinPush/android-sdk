package com.twincoders.twinpush.sdk;

import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.security.GeneralSecurityException;
import java.util.Collections;
import java.util.Map;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE)
public class LegacyPreferencesTest {
    // Inner ciphertext from the device-generated androidTest fixture for "synthetic-udid".
    private static final String ENCODED_ALIAS = "EEeMqEfPF3gu8JLmyrJPgA==\n";
    private Context context;
    private SharedPreferences plain;
    private PreferenceMigration reader;

    @Before public void openLegacyStores() {
        context = RuntimeEnvironment.getApplication();
        plain = context.getSharedPreferences("TwinPushPrefs", Context.MODE_PRIVATE);
        reader = new PreferenceMigration(context);
    }

    @Test public void recoversOldAliasUsingAndroidIdWhenNoCustomUdidWasSaved() throws Exception {
        Settings.Secure.putString(context.getContentResolver(), Settings.Secure.ANDROID_ID, "synthetic-udid");
        plain.edit().putString("DEVICE_ALIAS", ENCODED_ALIAS).putString("DEVICE_ID", "device-24").commit();
        Map<String, String> values = reader.read();
        assertEquals("Álex de prueba", values.get(TwinPushPreferences.digest("DEVICE_ALIAS")));
        assertEquals("device-24", values.get(TwinPushPreferences.digest("DEVICE_ID")));
        assertEquals(ENCODED_ALIAS, plain.getString("DEVICE_ALIAS", null));
    }

    @Test public void aMissingDeviceIdentifierCanBeRestoredBeforeRetrying() throws Exception {
        Settings.Secure.putString(context.getContentResolver(), Settings.Secure.ANDROID_ID, null);
        plain.edit().putString("DEVICE_ALIAS", ENCODED_ALIAS).commit();
        assertThrows(GeneralSecurityException.class, reader::read);
        plain.edit().putString("DEVICE_UDID", "synthetic-udid").commit();
        assertEquals("Álex de prueba", reader.read().get(TwinPushPreferences.digest("DEVICE_ALIAS")));
    }

    @Test public void anUnsupportedPlainValueLeavesAllOriginalSettingsAvailable() {
        plain.edit().putString("DEVICE_ID", "registered").putStringSet("unexpected", Collections.singleton("x")).commit();
        assertThrows(GeneralSecurityException.class, reader::read);
        assertEquals("registered", plain.getString("DEVICE_ID", null));
        assertEquals(Collections.singleton("x"), plain.getStringSet("unexpected", null));
    }
}
