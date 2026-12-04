package com.twincoders.twinpush.sdk.communications.requests.register;

import com.twincoders.twinpush.sdk.entities.RegistrationInfo;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE)
public class RegisterRequestTest {
    private final List<String> ids = new ArrayList<>();
    private final List<String> aliases = new ArrayList<>();
    private final List<Exception> errors = new ArrayList<>();
    private final RegisterRequest.Listener listener = new RegisterRequest.Listener() {
        @Override public void onRegistrationSuccess(String deviceId, String alias) {
            ids.add(deviceId);
            aliases.add(alias);
        }

        @Override public void onError(Exception error) {
            errors.add(error);
        }
    };

    private void receive(String response) {
        new RegisterRequest("app", new RegistrationInfo(), listener).onResponseProcess(response);
    }

    @Test public void returnsDeviceIdAndOptionalAlias() {
        receive("{\"objects\":[{\"id\":\"device-1\",\"alias_device\":\"employee\"}]}");
        assertEquals(Collections.singletonList("device-1"), ids);
        assertEquals(Collections.singletonList("employee"), aliases);
        assertTrue(errors.isEmpty());
    }

    @Test public void acceptsAnAnonymousDeviceWithANumericId() {
        receive("{\"objects\":[{\"id\":42,\"alias_device\":null}]}");
        assertEquals(Collections.singletonList("42"), ids);
        assertNull(aliases.get(0));
        assertTrue(errors.isEmpty());
    }

    @Test public void anIncompleteResponseCannotReportASuccessfulRegistration() {
        String[] responses = {"{}", "{\"objects\":[]}", "{\"objects\":[{}]}",
                "{\"objects\":[{\"id\":null}]}", "{\"objects\":[{\"id\":\"  \"}]}", "{\"objects\":[{\"id\":true}]}"};
        for (String response : responses) {
            ids.clear();
            errors.clear();
            receive(response);
            assertTrue(response, ids.isEmpty());
            assertEquals(response, 1, errors.size());
        }
    }

    @Test public void forwardsServerValidationErrorsWithoutRegistering() {
        receive("{\"errors\":{\"message\":[\"Invalid alias\",\"Missing token\"]}}");
        assertEquals(1, errors.size());
        assertEquals("Invalid alias\nMissing token", errors.get(0).getMessage());
        assertTrue(ids.isEmpty());
    }
}
