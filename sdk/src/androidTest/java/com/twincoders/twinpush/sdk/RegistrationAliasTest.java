package com.twincoders.twinpush.sdk;

import android.content.Context;
import androidx.test.platform.app.InstrumentationRegistry;
import com.twincoders.twinpush.sdk.communications.TwinPushRequestFactory;
import com.twincoders.twinpush.sdk.communications.TwinRequest;
import com.twincoders.twinpush.sdk.communications.TwinRequestLauncher;
import com.twincoders.twinpush.sdk.entities.TwinPushOptions;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Field;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

public class RegistrationAliasTest {
    private final Context context = new PreferencesTestContext();
    private final BlockingQueue<TwinRequest> requests = new LinkedBlockingQueue<>();
    private TwinPushRequestFactory factory;
    private Field launcherField;
    private TwinRequestLauncher originalLauncher;
    private DefaultTwinPushSDK sdk;

    @Before public void setUp() throws Exception {
        sdk = openSdk();
        TwinPushOptions options = new TwinPushOptions();
        options.twinPushAppId = "test-app";
        options.twinPushApiKey = "test-key";
        options.subdomain = "test";
        assertTrue(sdk.setup(options));
        factory = TwinPushRequestFactory.getSharedinstance(context);
        launcherField = TwinPushRequestFactory.class.getDeclaredField("requestLauncher");
        launcherField.setAccessible(true);
        originalLauncher = (TwinRequestLauncher) launcherField.get(factory);
        launcherField.set(factory, new TwinRequestLauncher() {
            @Override public Context getContext() { return context; }
            @Override public void launchRequest(TwinRequest request) { requests.add(request); }
            @Override public void cancelRequest(TwinRequest request) {}
        });
    }

    @After public void restoreLauncher() throws Exception {
        if (originalLauncher != null) launcherField.set(factory, originalLauncher);
    }

    private DefaultTwinPushSDK openSdk() {
        return new DefaultTwinPushSDK(context) {
            @Override public void getFirebaseToken(GetTokenListener listener) {
                listener.onTokenSuccess("test-push-token");
            }
        };
    }

    private void respond(String deviceJson) throws Exception {
        TwinRequest request = requests.poll(5, TimeUnit.SECONDS);
        assertNotNull("Expected a registration request", request);
        request.onResponseProcess("{\"objects\":[" + deviceJson + "]}");
    }

    private CompletableFuture<String> registerWithListener(String alias) {
        CompletableFuture<String> result = new CompletableFuture<>();
        sdk.register(alias, new TwinPushSDK.OnRegistrationListener() {
            @Override public void onRegistrationSuccess(String value) { result.complete(value); }
            @Override public void onRegistrationError(Exception error) { result.completeExceptionally(error); }
        });
        return result;
    }

    @Test public void recoversServerAliasAndSkipsTheNextRequestAfterReopening() throws Exception {
        sdk.register();
        respond("{\"id\":\"device\",\"alias_device\":\"campus\"}");

        sdk = openSdk();
        assertEquals("device", sdk.getDeviceId());
        assertEquals("campus", sdk.getDeviceAlias());
        assertEquals("campus", registerWithListener(null).get(5, TimeUnit.SECONDS));
        assertTrue(requests.isEmpty());
    }

    @Test public void listenerReceivesRecoveredAliasAndAnExplicitAliasTakesPrecedence() throws Exception {
        CompletableFuture<String> recovered = registerWithListener(null);
        respond("{\"id\":\"device\",\"alias_device\":\"campus\"}");
        assertEquals("campus", recovered.get(5, TimeUnit.SECONDS));
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();

        CompletableFuture<String> renamed = registerWithListener("staff");
        respond("{\"id\":\"device\",\"alias_device\":\"STAFF\"}");
        assertEquals("staff", renamed.get(5, TimeUnit.SECONDS));
        assertEquals("staff", openSdk().getDeviceAlias());
    }

    @Test public void deviceWithoutAServerAliasRemainsAnonymous() throws Exception {
        CompletableFuture<String> result = registerWithListener(null);
        respond("{\"id\":\"device\",\"alias_device\":null}");
        assertNull(result.get(5, TimeUnit.SECONDS));
        assertNull(openSdk().getDeviceAlias());
    }
}
