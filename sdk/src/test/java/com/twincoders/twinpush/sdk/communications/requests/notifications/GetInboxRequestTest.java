package com.twincoders.twinpush.sdk.communications.requests.notifications;

import android.net.Uri;
import com.twincoders.twinpush.sdk.entities.InboxNotification;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE)
public class GetInboxRequestTest implements GetInboxRequest.Listener {
    private List<InboxNotification> items;
    private int pages;
    private Exception error;

    @Override public void onSuccess(List<InboxNotification> items, int pages) {
        this.items = items;
        this.pages = pages;
    }

    @Override public void onError(Exception error) {
        this.error = error;
    }

    @Test public void firstPageAndTagFiltersAreEncodedForTheServer() {
        List<String> tags = Arrays.asList("A&B", "aula 1");
        GetInboxRequest request = new GetInboxRequest("app", "dev/1", tags, Collections.singletonList("old"), 0, 25, this) {
            @Override public String getBaseURL() { return "https://example.test/api/v2"; }
        };
        Uri uri = Uri.parse(request.getURL());
        assertEquals(Arrays.asList("api", "v2", "apps", "app", "devices", "dev/1", "inbox"), uri.getPathSegments());
        assertEquals("1", uri.getQueryParameter("page"));
        assertEquals("25", uri.getQueryParameter("per_page"));
        assertEquals(tags, uri.getQueryParameters("tags[]"));
        assertEquals(Collections.singletonList("old"), uri.getQueryParameters("no_tags[]"));
    }

    @Test public void readsUnreadInboxEntryAndLegacyNotificationDate() {
        GetInboxRequest request = new GetInboxRequest("app", "device", null, null, 0, 10, this);
        request.onResponseProcess("{\"total_pages\":3,\"objects\":[{\"id\":\"inbox-1\",\"open_at\":null,"
                + "\"created_at\":\"2026-03-04 10:11:12 UTC\",\"notification\":{\"id\":\"push-1\","
                + "\"send_since\":\"2026-03-03 08:09:10 UTC\",\"alert\":\"Aviso\",\"custom_properties\":{}}}]}");
        assertNull(error);
        assertEquals(3, pages);
        assertEquals(1, items.size());
        InboxNotification entry = items.get(0);
        assertEquals("inbox-1", entry.getId());
        assertNull(entry.getOpenAt());
        assertEquals(Instant.parse("2026-03-04T10:11:12Z").toEpochMilli(), entry.getCreatedAt().getTime());
        assertEquals("push-1", entry.getNotification().getId());
        assertEquals("Aviso", entry.getNotification().getMessage());
        assertEquals(Instant.parse("2026-03-03T08:09:10Z").toEpochMilli(), entry.getNotification().getDate().getTime());
    }

    @Test public void missingNotificationReportsAnErrorInsteadOfAPartialInbox() {
        GetInboxRequest request = new GetInboxRequest("app", "device", null, null, 0, 10, this);
        request.onResponseProcess("{\"objects\":[{\"id\":\"entry-without-notification\"}]}");
        assertNotNull(error);
        assertNull(items);
    }
}
