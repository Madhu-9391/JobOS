package com.jobos.application.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobos.application.dto.ApplicationResponse;
import com.jobos.application.entity.Application;
import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class ApplicationResponseCacheTest {
    private final UUID user = UUID.randomUUID();
    private final UUID other = UUID.randomUUID();

    private static class Reads extends ApplicationReadService {
        String version = "v1";
        String dataVersion = null;
        String notes = "original";
        int loads, versionReads, uncached;
        boolean fail;
        Reads() { super(null); }
        @Override public String currentVersion() { versionReads++; return version; }
        @Override public List<ApplicationResponse> list(UUID id, Application.Stage stage) {
            uncached++;
            return rows(id, stage);
        }
        @Override public SnapshotList snapshotList(UUID id, Application.Stage stage) {
            loads++;
            if (fail) throw new IllegalStateException("database failure");
            return new SnapshotList(dataVersion == null ? version : dataVersion, rows(id, stage));
        }
        private List<ApplicationResponse> rows(UUID id, Application.Stage stage) {
            return List.of(new ApplicationResponse(id, id, "Job", "Company", null,
                stage == null ? "APPLIED" : stage.name(), null, notes, null, null, null));
        }
    }

    private ApplicationResponseCache cache(Reads reads, boolean enabled) {
        return new ApplicationResponseCache(reads, new ObjectMapper(), enabled);
    }
    private String json(ApplicationResponseCache cache, UUID user, Application.Stage stage) {
        return new String(cache.json(user, stage), StandardCharsets.UTF_8);
    }

    @Test void sameSnapshotReusesSerializedPayloadButStillChecksDatabase() {
        var reads = new Reads(); var cache = cache(reads, true);
        assertEquals(json(cache, user, null), json(cache, user, null));
        assertEquals(1, reads.loads); assertEquals(2, reads.versionReads);
        assertEquals(1, cache.hitCount()); assertEquals(1, cache.missCount());
    }
    @Test void committedSnapshotChangeReloadsData() {
        var reads = new Reads(); var cache = cache(reads, true);
        assertTrue(json(cache, user, null).contains("original"));
        reads.version = "v2"; reads.notes = "changed";
        assertTrue(json(cache, user, null).contains("changed"));
        assertEquals(2, reads.loads);
    }
    @Test void cacheKeysIsolateUsersAndStages() {
        var reads = new Reads(); var cache = cache(reads, true);
        assertTrue(json(cache, user, null).contains(user.toString()));
        assertTrue(json(cache, other, null).contains(other.toString()));
        assertTrue(json(cache, user, Application.Stage.OA).contains("OA"));
        assertEquals(3, reads.loads);
        assertTrue(json(cache, user, null).contains("APPLIED"));
        assertEquals(3, reads.loads);
    }
    @Test void missUsesVersionFromDataStatementNotEarlierCheck() {
        var reads = new Reads(); var cache = cache(reads, true);
        reads.dataVersion = "v2"; json(cache, user, null);
        reads.version = "v2"; json(cache, user, null);
        assertEquals(1, reads.loads);
    }
    @Test void failedRefreshNeverServesPreviousSnapshot() {
        var reads = new Reads(); var cache = cache(reads, true);
        json(cache, user, null); reads.version = "v2"; reads.fail = true;
        assertThrows(IllegalStateException.class, () -> json(cache, user, null));
        reads.fail = false; reads.notes = "new";
        assertTrue(json(cache, user, null).contains("new"));
    }
    @Test void oversizedResponseIsNotRetained() {
        var reads = new Reads(); var cache = cache(reads, true);
        reads.notes = "a".repeat(270_000);
        json(cache, user, null); json(cache, user, null);
        assertEquals(2, reads.loads); assertEquals(0, cache.hitCount());
    }
    @Test void disabledCacheUsesNormalReader() {
        var reads = new Reads(); var cache = cache(reads, false);
        json(cache, user, null); json(cache, user, null);
        assertEquals(2, reads.uncached); assertEquals(0, reads.versionReads);
        assertEquals(0, reads.loads);
    }
    @Test void entryLimitEvictsLeastRecentlyUsed() {
        var reads = new Reads(); var cache = cache(reads, true);
        json(cache, user, null);
        for (int i = 0; i < 128; i++) json(cache, UUID.randomUUID(), null);
        assertEquals(129, reads.loads);
        json(cache, user, null);
        assertEquals(130, reads.loads);
    }
}
