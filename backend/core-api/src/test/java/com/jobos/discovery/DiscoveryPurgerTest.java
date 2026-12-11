package com.jobos.discovery;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobos.discovery.entity.ApifyCredential;
import com.jobos.discovery.entity.DiscoveryRun;
import com.jobos.discovery.entity.DiscoverySource;
import com.jobos.discovery.service.DiscoveryPurger;
import com.jobos.discovery.testsupport.InMemoryDiscoveryStore;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class DiscoveryPurgerTest {

    private final InMemoryDiscoveryStore store = new InMemoryDiscoveryStore();
    private final DiscoveryPurger purger = new DiscoveryPurger(store.credentialRepository(), store.sourceRepository(), store.runRepository(), store.auditService(new ObjectMapper()));
    private final UUID leaving = UUID.randomUUID();
    private final UUID staying = UUID.randomUUID();

    private void populate(UUID user) {
        store.credentials.put(user, ApifyCredential.builder().userId(user).encryptedToken(new byte[]{1}).keyVersion(1).tokenLast4("abcd").build());
        DiscoverySource source = DiscoverySource.builder().id(UUID.randomUUID()).userId(user).label("s").build();
        store.sources.add(source);
        store.runs.add(DiscoveryRun.builder().id(UUID.randomUUID()).sourceId(source.getId()).userId(user).build());
    }

    @Test
    void aLeavingUsersTokenSourcesAndRunsAreAllRemovedAndNobodyElsesAre() {
        populate(leaving);
        populate(staying);

        purger.purgeAllForUser(leaving);

        assertFalse(store.credentials.containsKey(leaving));
        assertTrue(store.sources.stream().noneMatch(s -> s.getUserId().equals(leaving)));
        assertTrue(store.runs.stream().noneMatch(r -> r.getUserId().equals(leaving)));
        assertTrue(store.credentials.containsKey(staying));
        assertEquals(1, store.sources.size());
        assertEquals(1, store.runs.size());
        assertTrue(store.audit.stream().anyMatch(e -> e.startsWith("DISCOVERY_DATA_PURGED") && e.contains("hadToken=true")));
    }

    @Test
    void aUserWithNothingStoredLeavesNoAuditNoise() {
        purger.purgeAllForUser(leaving);
        assertTrue(store.audit.isEmpty());
    }

    @Test
    void aUserWhoNeverConnectedButHasSourcesIsStillPurged() {
        store.sources.add(DiscoverySource.builder().id(UUID.randomUUID()).userId(leaving).label("s").build());

        purger.purgeAllForUser(leaving);

        assertTrue(store.sources.isEmpty());
        assertTrue(store.audit.stream().anyMatch(e -> e.contains("hadToken=false")));
    }
}
