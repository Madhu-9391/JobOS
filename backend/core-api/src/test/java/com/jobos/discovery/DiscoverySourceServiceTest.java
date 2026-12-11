package com.jobos.discovery;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobos.aiprovider.testsupport.InMemoryAiStore;
import com.jobos.aiprovider.testsupport.InMemoryRateLimiter;
import com.jobos.common.exception.AuthException;
import com.jobos.discovery.dto.CreateSourceRequest;
import com.jobos.discovery.dto.SourceResponse;
import com.jobos.discovery.dto.UpdateSourceRequest;
import com.jobos.discovery.entity.ApifyCredential;
import com.jobos.discovery.entity.DiscoverySource;
import com.jobos.discovery.entity.DiscoverySource.Portal;
import com.jobos.discovery.service.ApifyCredentialService;
import com.jobos.discovery.service.DiscoverySourceService;
import com.jobos.discovery.testsupport.InMemoryDiscoveryStore;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class DiscoverySourceServiceTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final InMemoryDiscoveryStore store = new InMemoryDiscoveryStore();
    private final UUID me = UUID.randomUUID();
    private final UUID someoneElse = UUID.randomUUID();
    private final DiscoverySourceService service;

    DiscoverySourceServiceTest() {
        ApifyCredentialService credentials = new ApifyCredentialService(store.credentialRepository(), store.sourceRepository(), null,
                InMemoryAiStore.newCipher(), store.auditService(mapper), new InMemoryRateLimiter());
        service = new DiscoverySourceService(store.sourceRepository(), credentials, store.auditService(mapper));
    }

    private void connectApify(UUID user) {
        store.credentials.put(user, ApifyCredential.builder().userId(user).encryptedToken(new byte[]{1}).keyVersion(1).tokenLast4("abcd").build());
    }

    private void markPreviewed(UUID sourceId) {
        store.sources.stream().filter(source -> source.getId().equals(sourceId)).findFirst()
                .orElseThrow().setPreviewedAt(Instant.now());
    }

    private JsonNode json(String text) throws Exception {
        return mapper.readTree(text);
    }

    private CreateSourceRequest create(String label, Portal portal, boolean acknowledged) throws Exception {
        return new CreateSourceRequest(label, portal, "someone/jobs-scraper", json("{\"keywords\":\"java\"}"), null, null, null, acknowledged);
    }

    private String codeOf(Throwable t) {
        return ((AuthException) t).getErrorCode();
    }

    @Test
    void aNewSourceStartsSwitchedOffWithSensibleDefaults() throws Exception {
        SourceResponse created = service.create(me, create("Naukri Java", Portal.OTHER, false));

        assertFalse(created.enabled());
        assertEquals(50, created.maxItems());
        assertEquals(1440, created.intervalMinutes());
        assertEquals("someone~jobs-scraper", created.actorId());   // stored in the API form
        assertNull(created.previewedAt());
    }

    @Test
    void portalsWhoseTermsProhibitCollectionNeedAnAcknowledgementOthersDoNot() throws Exception {
        for (Portal portal : new Portal[]{Portal.LINKEDIN, Portal.NAUKRI, Portal.WELLFOUND, Portal.INSTAHYRE}) {
            assertEquals("PORTAL_ACK_REQUIRED", codeOf(assertThrows(AuthException.class, () -> service.create(me, create("x-" + portal, portal, false)))));
        }
        SourceResponse acknowledged = service.create(me, create("LinkedIn", Portal.LINKEDIN, true));
        assertNotNull(acknowledged.acknowledgedAt());
        assertNull(service.create(me, create("Careers page", Portal.OTHER, false)).acknowledgedAt());
    }

    @Test
    void actorIdsLabelsAndLimitsAreValidated() throws Exception {
        assertEquals("INVALID_ACTOR_ID", codeOf(assertThrows(AuthException.class, () -> service.create(me,
                new CreateSourceRequest("a", Portal.OTHER, "../x", json("{}"), null, null, null, false)))));
        assertEquals("INVALID_SOURCE_LABEL", codeOf(assertThrows(AuthException.class, () -> service.create(me, create("   ", Portal.OTHER, false)))));
        assertEquals("INVALID_SOURCE_LABEL", codeOf(assertThrows(AuthException.class, () -> service.create(me, create("x".repeat(101), Portal.OTHER, false)))));
        for (int bad : new int[]{0, 201}) {
            assertEquals("INVALID_MAX_ITEMS", codeOf(assertThrows(AuthException.class, () -> service.create(me,
                    new CreateSourceRequest("m" + bad, Portal.OTHER, "a/b", json("{}"), null, bad, null, false)))));
        }
        assertEquals("INVALID_INTERVAL", codeOf(assertThrows(AuthException.class, () -> service.create(me,
                new CreateSourceRequest("i", Portal.OTHER, "a/b", json("{}"), null, null, 59, false)))));
        service.create(me, new CreateSourceRequest("ok", Portal.OTHER, "a/b", json("{}"), null, 200, 60, false));   // the edges are allowed
    }

    @Test
    void labelsAreUniquePerUserButDifferentUsersMayReuseThem() throws Exception {
        service.create(me, create("Same", Portal.OTHER, false));

        assertEquals("SOURCE_LABEL_EXISTS", codeOf(assertThrows(AuthException.class, () -> service.create(me, create("Same", Portal.OTHER, false)))));
        service.create(someoneElse, create("Same", Portal.OTHER, false));
    }

    @Test
    void aSourceInputThatCarriesALoginOrCookieOrTokenIsRefusedWhereverItHides() throws Exception {
        String[] hiding = {
                "{\"cookie\":\"li_at=AQEDAT...\"}", "{\"password\":\"hunter2\"}", "{\"apiToken\":\"x\"}", "{\"Authorization\":\"Bearer x\"}",
                "{\"search\":{\"auth\":{\"sessionId\":\"abc\"}}}", "{\"startUrls\":[{\"url\":\"https://x\",\"cookies\":\"a=b\"}]}", "{\"li_at\":\"x\"}"};
        for (String input : hiding) {
            AuthException e = assertThrows(AuthException.class, () -> service.create(me,
                    new CreateSourceRequest("s" + input.hashCode(), Portal.OTHER, "a/b", json(input), null, null, null, false)));
            assertEquals("INPUT_CONTAINS_CREDENTIALS", e.getErrorCode(), input);
            assertFalse(e.getMessage().contains("hunter2"));   // the key name may be shown, never the value
        }
        service.create(me, new CreateSourceRequest("fine", Portal.OTHER, "a/b",
                json("{\"keywords\":\"java developer\",\"location\":\"Bengaluru\",\"startUrls\":[{\"url\":\"https://example.com/careers\"}],\"maxResults\":50}"), null, null, null, false));
    }

    @Test
    void anOversizedOrOddlyShapedInputIsRefused() throws Exception {
        String huge = "{\"q\":\"" + "x".repeat(21_000) + "\"}";
        String deep = "{\"a\":{\"b\":{\"c\":{\"d\":{\"e\":{\"f\":{\"g\":1}}}}}}}";
        for (String input : new String[]{huge, deep, "[1,2,3]", "\"text\""}) {
            assertEquals("INVALID_SOURCE_INPUT", codeOf(assertThrows(AuthException.class, () -> service.create(me,
                    new CreateSourceRequest("o" + input.length(), Portal.OTHER, "a/b", json(input), null, null, null, false)))));
        }
    }

    @Test
    void theFieldMappingMustNameKnownFieldsAndPlainPaths() throws Exception {
        for (String mapping : new String[]{"{\"salary2\":\"x\"}", "{\"title\":5}", "{\"title\":\"a b\"}", "{\"title\":\"x;drop\"}", "[1]"}) {
            assertEquals("INVALID_FIELD_MAPPING", codeOf(assertThrows(AuthException.class, () -> service.create(me,
                    new CreateSourceRequest("m" + mapping.length(), Portal.OTHER, "a/b", json("{}"), json(mapping), null, null, false)))));
        }
        SourceResponse ok = service.create(me, new CreateSourceRequest("ok", Portal.OTHER, "a/b", json("{}"), json("{\"title\":\"jobTitle\",\"company\":\"company.name\"}"), null, null, false));
        assertEquals("company.name", ok.fieldMapping().get("company").asText());
        SourceResponse cleared = service.update(me, ok.id(), new UpdateSourceRequest(null, null, null, json("{}"), null, null, null, null));
        assertNull(cleared.fieldMapping());
    }

    @Test
    void aSourceCannotBeSwitchedOnWithoutTheUsersOwnApifyAccount() throws Exception {
        SourceResponse source = service.create(me, create("s", Portal.OTHER, false));

        AuthException e = assertThrows(AuthException.class, () -> service.update(me, source.id(), new UpdateSourceRequest(null, null, null, null, null, null, true, null)));
        assertEquals("APIFY_NOT_CONNECTED", e.getErrorCode());

        connectApify(me);
        markPreviewed(source.id());
        assertTrue(service.update(me, source.id(), new UpdateSourceRequest(null, null, null, null, null, null, true, null)).enabled());
    }

    @Test
    void anotherUsersApifyAccountDoesNotCountForMe() throws Exception {
        connectApify(someoneElse);
        SourceResponse source = service.create(me, create("s", Portal.OTHER, false));

        assertEquals("APIFY_NOT_CONNECTED", codeOf(assertThrows(AuthException.class,
                () -> service.update(me, source.id(), new UpdateSourceRequest(null, null, null, null, null, null, true, null)))));
    }

    @Test
    void aPortalSourceWithoutItsAcknowledgementOnFileCannotBeSwitchedOn() throws Exception {
        connectApify(me);
        DiscoverySource legacy = DiscoverySource.builder().id(UUID.randomUUID()).userId(me).label("old").portal(Portal.LINKEDIN).actorId("a~b")
                .maxItems(50).intervalMinutes(1440).createdAt(Instant.now()).updatedAt(Instant.now()).build();
        store.sources.add(legacy);
        legacy.setPreviewedAt(Instant.now());

        assertEquals("PORTAL_ACK_REQUIRED", codeOf(assertThrows(AuthException.class,
                () -> service.update(me, legacy.getId(), new UpdateSourceRequest(null, null, null, null, null, null, true, null)))));

        assertTrue(service.update(me, legacy.getId(), new UpdateSourceRequest(null, null, null, null, null, null, true, true)).enabled());   // acknowledging in the same request is fine
    }

    @Test
    void atMostFiveSourcesCanBeOnAndTenCanExist() throws Exception {
        connectApify(me);
        SourceResponse[] sources = new SourceResponse[DiscoverySourceService.MAX_SOURCES];
        for (int i = 0; i < sources.length; i++) {
            sources[i] = service.create(me, create("s" + i, Portal.OTHER, false));
        }
        assertEquals("TOO_MANY_SOURCES", codeOf(assertThrows(AuthException.class, () -> service.create(me, create("eleven", Portal.OTHER, false)))));

        for (int i = 0; i < DiscoverySourceService.MAX_ENABLED_SOURCES; i++) {
            markPreviewed(sources[i].id());
            service.update(me, sources[i].id(), new UpdateSourceRequest(null, null, null, null, null, null, true, null));
        }
        markPreviewed(sources[5].id());
        assertEquals("TOO_MANY_ENABLED_SOURCES", codeOf(assertThrows(AuthException.class,
                () -> service.update(me, sources[5].id(), new UpdateSourceRequest(null, null, null, null, null, null, true, null)))));
    }

    @Test
    void changingWhatASourceDoesSwitchesItOffAndMakesItBeTestedAgain() throws Exception {
        connectApify(me);
        SourceResponse source = service.create(me, create("s", Portal.OTHER, false));
        markPreviewed(source.id());
        service.update(me, source.id(), new UpdateSourceRequest(null, null, null, null, null, null, true, null));
        store.sources.get(0).setPreviewedAt(Instant.now());

        SourceResponse changed = service.update(me, source.id(), new UpdateSourceRequest(null, null, json("{\"keywords\":\"python\"}"), null, null, null, null, null));

        assertFalse(changed.enabled());
        assertNull(changed.previewedAt());
    }

    @Test
    void sourcesAreOwnerScopedSoSomeoneElsesLooksLikeItDoesNotExist() throws Exception {
        SourceResponse mine = service.create(me, create("mine", Portal.OTHER, false));
        service.create(someoneElse, create("theirs", Portal.OTHER, false));

        assertEquals(1, service.list(me).size());
        assertEquals("SOURCE_NOT_FOUND", codeOf(assertThrows(AuthException.class, () -> service.update(someoneElse, mine.id(), new UpdateSourceRequest(null, null, null, null, null, null, null, null)))));
        assertEquals("SOURCE_NOT_FOUND", codeOf(assertThrows(AuthException.class, () -> service.delete(someoneElse, mine.id()))));
        assertEquals("SOURCE_NOT_FOUND", codeOf(assertThrows(AuthException.class, () -> service.getOwned(someoneElse, mine.id()))));
        assertEquals(2, store.sources.size());
    }

    @Test
    void changesAreAuditedByWhatChangedNeverWithTheInputValues() throws Exception {
        SourceResponse source = service.create(me, new CreateSourceRequest("s", Portal.OTHER, "a/b", json("{\"keywords\":\"sentinel-value-123\"}"), null, null, null, false));
        service.update(me, source.id(), new UpdateSourceRequest("renamed", null, json("{\"keywords\":\"sentinel-value-456\"}"), null, null, null, null, null));
        service.delete(me, source.id());

        assertTrue(store.audit.stream().anyMatch(e -> e.startsWith("DISCOVERY_SOURCE_ADDED")));
        assertTrue(store.audit.stream().anyMatch(e -> e.startsWith("DISCOVERY_SOURCE_UPDATED") && e.contains("label") && e.contains("input")));
        assertTrue(store.audit.stream().anyMatch(e -> e.startsWith("DISCOVERY_SOURCE_REMOVED")));
        assertTrue(store.audit.stream().noneMatch(e -> e.contains("sentinel-value")));
    }
}
