package com.twincoders.twinpush.sdk;

import android.content.Context;

/** These artifacts only use the current store, even when an older installation left preferences behind. */
final class PreferenceMigration {
    PreferenceMigration(Context context) {}

    void migrateInto(TwinPushPreferences store, boolean newStore) {}

    void clearAfterCommit() {}
}
