package com.twincoders.twinpush.sdk;

import android.content.Context;
import android.content.SharedPreferences;
import com.twincoders.twinpush.sdk.entities.Platform;
import com.twincoders.twinpush.sdk.entities.RegistrationInfo;
import com.twincoders.twinpush.sdk.entities.TwinPushOptions;
import org.junit.Test;

import static org.junit.Assert.*;

public class NoCbcPreferencesTest {
    @Test public void skippingMigrationLeavesLegacyFilesIntactAndAllowsANewRegistration() {
        Context context = new PreferencesTestContext();
        SharedPreferences plain = context.getSharedPreferences("TwinPushPrefs", Context.MODE_PRIVATE);
        SharedPreferences encrypted = context.getSharedPreferences("TwinPushPrefsSec", Context.MODE_PRIVATE);
        assertTrue(plain.edit().putString("DEVICE_ID", "old-device").commit());
        assertTrue(encrypted.edit().putString("old-entry", "opaque").commit());

        DefaultTwinPushSDK sdk = new DefaultTwinPushSDK(context);
        TwinPushOptions options = new TwinPushOptions();
        options.twinPushAppId = "test-app";
        options.twinPushApiKey = "test-token";
        options.subdomain = "test";
        assertTrue(sdk.setup(options));
        assertFalse(sdk.isDeviceRegistered());
        assertNull(sdk.getDeviceAlias());

        RegistrationInfo info = RegistrationInfo.fromContext(context, Platform.ANDROID, "udid", "campus", "token");
        sdk.onRegistrationSuccess("new-device", info);
        DefaultTwinPushSDK reopened = new DefaultTwinPushSDK(context);
        assertTrue(reopened.isDeviceRegistered());
        assertEquals("new-device", reopened.getDeviceId());
        assertEquals("campus", reopened.getDeviceAlias());
        assertEquals("old-device", plain.getString("DEVICE_ID", null));
        assertEquals("opaque", encrypted.getString("old-entry", null));
    }
}
