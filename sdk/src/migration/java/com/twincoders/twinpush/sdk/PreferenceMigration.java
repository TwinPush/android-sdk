package com.twincoders.twinpush.sdk;

import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;
import android.util.Base64;

import com.twincoders.twinpush.sdk.logging.Ln;
import com.twincoders.twinpush.sdk.util.StringEncrypter;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

final class PreferenceMigration {
    private static final String LAST_LEGACY_REGISTRATION = "com.twincoders.twinpush.migration.lastRegistration";
    // Frozen names in the CBC store. The names of key records depended on the device serial.
    private static final String[] VALUE_NAMES = {
            "REGISTRATION_HASH", "REGISTRATION_MODE", "DEVICE_ID", "DEVICE_UDID", "DEVICE_ALIAS",
            "TWINPUSH_TOKEN", "TWINPUSH_APP_ID", "TWINPUSH_SUBDOMAIN", "TWINPUSH_CUSTOM_HOST",
            "PUSH_ACK_ENABLED", "PREFERRED_PLATFORM", "PREF_SILENT_RECEIVER", "LOCATION_LATITUDE",
            "LOCATION_LONGITUDE", "LOCATION_ALTITUDE", "LOCATION_PROVIDER", "LOCATION_ACCURACY",
            "LOCATION_TIME", "MONITOR_LOCATION_CHANGES", "LOCATION_MIN_UPDATE_TIME",
            "LOCATION_MIN_UPDATE_DISTANCE", "PREF_SSL_PUBLIC_KEY"
    };
    private final Context context;
    private final SharedPreferences encrypted;
    private final SharedPreferences plain;
    private boolean cleanup;

    PreferenceMigration(Context context) {
        this.context = context;
        encrypted = context.getSharedPreferences("TwinPushPrefsSec", Context.MODE_PRIVATE);
        plain = context.getSharedPreferences("TwinPushPrefs", Context.MODE_PRIVATE);
    }

    void migrateInto(TwinPushPreferences store, boolean newStore) throws GeneralSecurityException {
        String source = registrationSource();
        if (!newStore) {
            if (source == null) return;
            String previous = store.getString(LAST_LEGACY_REGISTRATION, null);
            if (source.equals(previous)) {
                // The import committed but the process may have stopped before cleanup.
                cleanup = true;
                return;
            }
            String superseded = "superseded:" + source;
            if (superseded.equals(previous)) return;
            if (store.getString("DEVICE_ID", null) != null) {
                // Keep the active registration and do not resurrect this source after sign-out.
                store.put(LAST_LEGACY_REGISTRATION, superseded);
                return;
            }
        }

        Map<String, String> values = read();
        String currentApp = store.getString("TWINPUSH_APP_ID", null);
        if (currentApp != null && !currentApp.equals(values.get(TwinPushPreferences.digest("TWINPUSH_APP_ID")))) {
            return;
        }
        store.importMissing(values);
        if (source != null) store.put(LAST_LEGACY_REGISTRATION, source);
        cleanup = true;
    }

    private String registrationSource() {
        // SecurePreferences writes a fresh IV on each registration, even for the same device ID.
        Object plainId = plain.getAll().get("DEVICE_ID");
        if (plainId != null) return TwinPushPreferences.digest("plain:" + plainId);
        Object encryptedId = encrypted.getAll().get(TwinPushPreferences.digest("DEVICE_ID"));
        return encryptedId == null ? null : TwinPushPreferences.digest("encrypted:" + encryptedId);
    }

    Map<String, String> read() throws GeneralSecurityException {
        Map<String, String> result = new HashMap<>();
        Map<String, ?> entries = encrypted.getAll();
        List<Keys> keys = new ArrayList<>();
        Map<String, String> values = new HashMap<>();
        for (Map.Entry<String, ?> entry : entries.entrySet()) {
            if (!(entry.getValue() instanceof String)) {
                throw new GeneralSecurityException("Unexpected legacy preference type");
            }
            String value = (String) entry.getValue();
            String[] parts = value.split(":", -1);
            // A truncated IV:MAC value has the same lengths as a key pair. Reject it
            // under a preference name before interpreting the two-field key records.
            if (parts.length == 2) {
                for (String name : VALUE_NAMES) {
                    if (TwinPushPreferences.digest(name).equals(entry.getKey())) {
                        throw new GeneralSecurityException("Truncated legacy preference");
                    }
                }
                keys.add(new Keys(parts));
            } else {
                values.put(entry.getKey(), value);
            }
        }
        for (Map.Entry<String, String> entry : values.entrySet()) {
            result.put(entry.getKey(), decrypt(entry.getValue(), keys));
        }
        // Older SDKs overlaid any remaining plain preferences onto the encrypted store.
        for (Map.Entry<String, ?> entry : plain.getAll().entrySet()) {
            Object value = entry.getValue();
            if (!(value instanceof String || value instanceof Number || value instanceof Boolean)) {
                throw new GeneralSecurityException("Unexpected plain TwinPush preference type");
            }
            result.put(TwinPushPreferences.digest(entry.getKey()), value.toString());
        }

        String alias = TwinPushPreferences.digest("DEVICE_ALIAS");
        String registration = TwinPushPreferences.digest("REGISTRATION_HASH");
        if (result.containsKey(alias) || result.containsKey(registration)) {
            String udid = result.get(TwinPushPreferences.digest("DEVICE_UDID"));
            if (udid == null) udid = Settings.Secure.getString(context.getContentResolver(), Settings.Secure.ANDROID_ID);
            if (udid == null) throw new GeneralSecurityException("Missing legacy device identifier");
            // These two values had a second, device-bound encryption layer.
            StringEncrypter reader = new StringEncrypter(udid);
            if (result.containsKey(alias)) result.put(alias, decryptDeviceValue(reader, result.get(alias)));
            if (result.containsKey(registration)) {
                result.put(registration, TwinPushPreferences.digest(decryptDeviceValue(reader, result.get(registration))));
            }
        }
        return result;
    }

    private static String decryptDeviceValue(StringEncrypter reader, String value) throws GeneralSecurityException {
        try {
            String decoded = reader.decryptString(value);
            if (decoded != null) return decoded;
        } catch (RuntimeException e) {
            throw new GeneralSecurityException("Invalid device-bound preference", e);
        }
        throw new GeneralSecurityException("Cannot decrypt device-bound preference");
    }

    private static final class Keys {
        final SecretKeySpec encryption;
        final SecretKeySpec integrity;

        Keys(String[] parts) throws GeneralSecurityException {
            byte[] aes = decode(parts[0]);
            byte[] hmac = decode(parts[1]);
            if (aes.length != 16 || hmac.length != 32) throw new GeneralSecurityException("Invalid legacy key lengths");
            encryption = new SecretKeySpec(aes, "AES");
            integrity = new SecretKeySpec(hmac, "HmacSHA256");
        }
    }

    private static byte[] decode(String value) throws GeneralSecurityException {
        try {
            return Base64.decode(value, Base64.NO_WRAP);
        } catch (IllegalArgumentException e) {
            throw new GeneralSecurityException("Invalid legacy preference encoding", e);
        }
    }

    private static String decrypt(String value, List<Keys> keys) throws GeneralSecurityException {
        // SecurePreferences stored empty strings verbatim.
        if (value.isEmpty()) return value;
        String[] parts = value.split(":", -1);
        if (parts.length != 3) throw new GeneralSecurityException("Invalid legacy preference format");
        byte[] iv = decode(parts[0]);
        byte[] tag = decode(parts[1]);
        byte[] encrypted = decode(parts[2]);
        if (iv.length != 16 || tag.length != 32 || encrypted.length == 0 || encrypted.length % 16 != 0) {
            throw new GeneralSecurityException("Invalid legacy preference length");
        }
        for (Keys pair : keys) {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(pair.integrity);
            mac.update(iv);
            if (MessageDigest.isEqual(tag, mac.doFinal(encrypted))) {
                Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
                cipher.init(Cipher.DECRYPT_MODE, pair.encryption, new IvParameterSpec(iv));
                return new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
            }
        }
        throw new GeneralSecurityException("Cannot authenticate legacy TwinPush preference");
    }

    void clearAfterCommit() {
        if (!cleanup) return;
        clear(encrypted);
        clear(plain);
    }

    private static void clear(SharedPreferences preferences) {
        if (!preferences.getAll().isEmpty() && !preferences.edit().clear().commit()) {
            Ln.w("Legacy TwinPush preference cleanup will be retried on next start");
        }
    }
}
