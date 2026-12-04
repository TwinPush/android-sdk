package com.twincoders.twinpush.sdk;

import android.content.Context;

import java.util.Collections;
import java.util.Map;

/** These artifacts only use the current store, even when an older installation left preferences behind. */
final class PreferenceMigration {
    PreferenceMigration(Context context) {}

    Map<String, String> read() {
        return Collections.emptyMap();
    }

    void clearAfterCommit() {}
}
