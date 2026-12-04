package com.twincoders.twinpush.sdk.communications.pinning;

import org.junit.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;

import static org.junit.Assert.*;

public class PinRepositoryTest {
    private static final String HOST = "push.example.test";
    private static final String ORIGIN = "https://" + HOST;
    private static final String APP = "test-app";
    // Public integration key of the signed test documents, independent of the SDK's encoder.
    private static final String ANCHOR = "tp-pinning-v1:6CML1v-SaWXnR9fhHuUs7r_AVMjUSPCrzjgJ3Caompk";
    private static final long EXPIRY = Instant.parse("2030-01-01T00:00:00Z").toEpochMilli();

    private byte[] persisted;
    private final PinRepository.Storage storage = (host, transaction) -> {
        assertEquals(HOST, host);
        persisted = transaction.apply(persisted);
    };
    private final PinRepository repository = new PinRepository(storage);

    private byte[] fixture(String name) throws IOException {
        try (InputStream input = getClass().getResourceAsStream("/pinning/" + name)) {
            assertNotNull(name, input);
            return input.readAllBytes();
        }
    }

    private PinRepository.Record record(String pinsFile) throws IOException {
        return new PinRepository.Record(ANCHOR, ORIGIN, APP, fixture("key.json"), fixture(pinsFile), HOST);
    }

    @Test public void acceptsRotationAndReopensOnlyForTheConfiguredAppAndOrigin() throws IOException {
        repository.accept(HOST, record("pins-v1.json"), EXPIRY - 1);
        repository.accept(HOST, record("pins-v2.json"), EXPIRY - 1);
        PinRepository reopened = new PinRepository(storage);
        PinRepository.Record cached = reopened.load(HOST, ORIGIN, APP, ANCHOR);
        assertEquals(2, cached.pins.version);
        assertEquals(2, cached.pins.pins.size());
        assertNull(reopened.load(HOST, ORIGIN, "another-app", ANCHOR));
        assertNull(reopened.load(HOST, ORIGIN + ":8443", APP, ANCHOR));
    }

    @Test public void allowsSamePublicationAgainAndRetainsLatestVersionOnRollback() throws IOException {
        PinRepository.Record latest = record("pins-v2.json");
        repository.accept(HOST, latest, EXPIRY - 1);
        repository.accept(HOST, latest, EXPIRY - 1);
        PinRepository.Record previous = record("pins-v1.json");
        assertThrows(PinningException.class, () -> repository.accept(HOST, previous, EXPIRY - 1));
        assertEquals(2, repository.load(HOST, ORIGIN, APP, ANCHOR).pins.version);
    }

    @Test public void refusesAnExpiredPublicationAtTheExactExpiryTime() throws IOException {
        PinRepository.Record record = record("pins-v1.json");
        assertThrows(PinningException.class, () -> repository.accept(HOST, record, EXPIRY));
        assertNull(repository.load(HOST, ORIGIN, APP, ANCHOR));
    }

    @Test public void rejectsAChangeToASignedExpiry() throws IOException {
        byte[] key = fixture("key.json");
        byte[] pins = new String(fixture("pins-v1.json"), StandardCharsets.UTF_8)
                .replace("2030-01-01", "2031-01-01").getBytes(StandardCharsets.UTF_8);
        assertThrows(PinningException.class, () -> new PinRepository.Record(ANCHOR, ORIGIN, APP, key, pins, HOST));
    }
}
