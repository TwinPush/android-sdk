package com.twincoders.twinpush.sdk;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import androidx.test.platform.app.InstrumentationRegistry;

import java.io.File;
import java.util.UUID;

import static org.junit.Assert.assertTrue;

final class PreferencesTestContext extends ContextWrapper {
    private final String prefix = UUID.randomUUID().toString();

    PreferencesTestContext() {
        super(InstrumentationRegistry.getInstrumentation().getTargetContext());
    }

    @Override public Context getApplicationContext() {
        return this;
    }

    @Override public File getNoBackupFilesDir() {
        File dir = new File(super.getNoBackupFilesDir(), prefix);
        if (!dir.isDirectory()) assertTrue(dir.mkdir());
        return dir;
    }

    @Override public SharedPreferences getSharedPreferences(String name, int mode) {
        return super.getSharedPreferences(prefix + name, mode);
    }
}
