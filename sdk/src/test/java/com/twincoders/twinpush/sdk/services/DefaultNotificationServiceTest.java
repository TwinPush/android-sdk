package com.twincoders.twinpush.sdk.services;

import com.twincoders.twinpush.sdk.notifications.PushNotification;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE)
public class DefaultNotificationServiceTest {
    private final DefaultNotificationService service = new DefaultNotificationService();

    @Test public void decodesASilentRichPushWithACustomChannel() {
        Map<String, String> payload = new HashMap<>();
        payload.put("tp_id", "n-1");
        payload.put("title", "Aviso");
        payload.put("message", "Cambio de horario");
        payload.put("tp_rich_url", "https://example.test/horario");
        payload.put("tags", "[\"campus\",\"tp_silent\"]");
        payload.put("custom", "{\"tp_channel_id\":\"avisos\"}");

        PushNotification push = service.getNotification(payload);
        assertEquals("n-1", push.getId());
        assertEquals("Aviso", push.getTitle());
        assertEquals("Cambio de horario", push.getMessage());
        assertEquals("https://example.test/horario", push.getRichURL());
        assertEquals(Arrays.asList("campus", "tp_silent"), push.getTags());
        assertEquals("avisos", push.getCustomProperties().get("tp_channel_id"));
        assertTrue(push.isSilent());
        assertTrue(push.isRichNotification());
    }

    @Test public void missingOptionalMetadataDefaultsToAnOrdinaryNotification() {
        PushNotification push = service.getNotification(Collections.singletonMap("tp_id", "n-2"));
        assertFalse(push.isSilent());
        assertFalse(push.hasTitle());
        assertFalse(push.isRichNotification());
        assertTrue(push.getCustomProperties().isEmpty());
    }

    @Test public void malformedOptionalJsonPreservesTheMessage() {
        Map<String, String> payload = new HashMap<>();
        payload.put("tp_id", "n-3");
        payload.put("message", "Mensaje");
        payload.put("tags", "[");
        payload.put("custom", "{");
        PushNotification push = service.getNotification(payload);
        assertEquals("n-3", push.getId());
        assertEquals("Mensaje", push.getMessage());
        assertTrue(push.getCustomProperties().isEmpty());
        assertTrue(push.getTags().isEmpty());
        assertFalse(push.isSilent());
    }
}
