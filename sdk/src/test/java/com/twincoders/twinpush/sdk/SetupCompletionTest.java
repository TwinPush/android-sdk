package com.twincoders.twinpush.sdk;

import android.os.Looper;
import com.twincoders.twinpush.sdk.communications.pinning.PinningController;
import com.twincoders.twinpush.sdk.communications.pinning.PinningRuntime;
import com.twincoders.twinpush.sdk.entities.TwinPushOptions;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 24, manifest = Config.NONE)
@LooperMode(LooperMode.Mode.PAUSED)
public class SetupCompletionTest implements TwinPushSDK.SetupListener {
    private int readyCalls;
    private final List<Exception> errors = new ArrayList<>();

    @Override public void onReady() {
        assertSame(Looper.getMainLooper(), Looper.myLooper());
        readyCalls++;
    }

    @Override public void onError(Exception error) {
        assertSame(Looper.getMainLooper(), Looper.myLooper());
        errors.add(error);
    }

    @Test public void setupRejectsMissingInternalCredentialsAndPostsItsError() {
        TwinPushSDK sdk = TwinPushSDK.getInstance(RuntimeEnvironment.getApplication());
        TwinPushOptions options = new TwinPushOptions();
        options.twinPushAppId = "test-app";
        options.subdomain = "test";
        assertFalse(sdk.setup(options, this));
        assertTrue(errors.isEmpty());
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(1, errors.size());
        assertTrue(errors.get(0) instanceof IllegalArgumentException);
        assertTrue(errors.get(0).getMessage().contains("API Key"));
        assertEquals(0, readyCalls);
    }

    @Test public void readyIsPostedOnceEvenAfterTheTimeoutWindow() {
        PinningController controller = PinningRuntime.get(RuntimeEnvironment.getApplication());
        new SetupCompletion(controller, controller.generation(), this).start();
        assertEquals(0, readyCalls);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(31));
        assertEquals(1, readyCalls);
        assertTrue(errors.isEmpty());
    }

    @Test public void supersededSetupReportsOneErrorEvenWhenReadinessWasAlreadyPosted() {
        PinningController controller = PinningRuntime.get(RuntimeEnvironment.getApplication());
        SetupCompletion pending = new SetupCompletion(controller, controller.generation(), this);
        pending.start();
        pending.cancel();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(31));
        assertEquals(0, readyCalls);
        assertEquals(1, errors.size());
        assertTrue(errors.get(0).getMessage().contains("superseded"));
    }
}
