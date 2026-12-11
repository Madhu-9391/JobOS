package com.jobos.discovery;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobos.aiprovider.testsupport.InMemoryAiStore;
import com.jobos.aiprovider.testsupport.InMemoryRateLimiter;
import com.jobos.aiprovider.testsupport.ScriptedServer;
import com.jobos.common.crypto.AesGcmSecretCipher;
import com.jobos.common.crypto.SecretCipher;
import com.jobos.common.exception.AuthException;
import com.jobos.discovery.apify.ApifyClient;
import com.jobos.discovery.apify.ApifyHttp;
import com.jobos.discovery.dto.ApifyStatusResponse;
import com.jobos.discovery.entity.ApifyCredential;
import com.jobos.discovery.entity.DiscoverySource;
import com.jobos.discovery.properties.ApifyProperties;
import com.jobos.discovery.service.ApifyCredentialService;
import com.jobos.discovery.testsupport.InMemoryDiscoveryStore;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The rule these tests protect: every user connects THEIR OWN Apify account. The platform has no key of its own,
 * a user's token is only ever used for that user, and it is stored encrypted and bound to them.
 */
class ApifyCredentialServiceTest {

    private static final String ALICE_TOKEN = "apify_api_AliceToken1234567890";
    private static final String BOB_TOKEN = "apify_api_BobToken0987654321xx";

    private final ObjectMapper mapper = new ObjectMapper();
    private final InMemoryDiscoveryStore store = new InMemoryDiscoveryStore();
    private final AesGcmSecretCipher cipher = InMemoryAiStore.newCipher();
    private final InMemoryRateLimiter limiter = new InMemoryRateLimiter();
    private final UUID alice = UUID.randomUUID();
    private final UUID bob = UUID.randomUUID();

    private ApifyCredentialService service(ScriptedServer server) {
        ApifyProperties props = new ApifyProperties();
        props.setBaseUrl(server.baseUrl());
        props.setTimeoutSeconds(5);
        ApifyClient client = new ApifyClient(new ApifyHttp(mapper, props), props, mapper);
        return new ApifyCredentialService(store.credentialRepository(), store.sourceRepository(), client, cipher, store.auditService(mapper), limiter);
    }

    private static String user(String name) {
        return "{\"data\":{\"username\":\"" + name + "\"}}";
    }

    @Test
    void connectingChecksTheTokenWithApifyThenStoresOnlyCiphertextBoundToTheUser() throws Exception {
        try (ScriptedServer server = new ScriptedServer()) {
            server.respond(200, user("alice-the-user"));
            ApifyCredentialService service = service(server);

            ApifyStatusResponse status = service.connect(alice, "  " + ALICE_TOKEN + "  ");

            assertTrue(status.connected());
            assertEquals("7890", status.tokenLast4());
            assertEquals("alice-the-user", status.username());
            assertEquals("Bearer " + ALICE_TOKEN, server.requests.get(0).headers().get("authorization"));   // Apify was asked first

            ApifyCredential stored = store.credentials.get(alice);
            assertFalse(new String(stored.getEncryptedToken(), StandardCharsets.ISO_8859_1).contains(ALICE_TOKEN));
            assertEquals(ALICE_TOKEN, cipher.decrypt(stored.getEncryptedToken(), stored.getKeyVersion(), alice + "|APIFY"));
            assertTrue(store.audit.stream().anyMatch(e -> e.startsWith("APIFY_CONNECTED")));
            assertTrue(store.audit.stream().noneMatch(e -> e.contains(ALICE_TOKEN)));
        }
    }

    @Test
    void actorInspectionUsesOnlyTheAuthenticatedUsersEncryptedTokenAndReturnsNoSecrets() throws Exception {
        try (ScriptedServer server = new ScriptedServer()) {
            ApifyCredentialService service = service(server);
            server.respond(200, user("alice"));
            service.connect(alice, ALICE_TOKEN);
            server.respond(200, """
                    {"data":{"id":"actor123456","name":"jobs","username":"alice","title":"Jobs",
                     "description":"Search jobs","isDeprecated":false,
                     "exampleRunInput":{"body":"{\\\"query\\\":\\\"java\\\"}"},
                     "taggedBuilds":{"latest":{"buildId":"build123456"}},
                     "deploymentKey":"never-return-this"}}
                    """);
            server.respond(200, """
                    {"data":{"buildNumber":"1.0.0","actorDefinition":{"input":{
                      "type":"object","properties":{"query":{"type":"string"}}}}}}
                    """);

            var inspected = service.inspectActor(alice, "alice/jobs");

            assertEquals("alice~jobs", inspected.actorId());
            assertTrue(inspected.schemaAvailable());
            assertEquals("java", inspected.exampleInput().path("query").asText());
            assertTrue(server.requests.subList(1, 3).stream().allMatch(request ->
                    ("Bearer " + ALICE_TOKEN).equals(request.headers().get("authorization"))));
            assertFalse(inspected.toString().contains("never-return-this"));
        }
    }

    @Test
    void actorInspectionCannotRunWithoutTheCurrentUsersOwnApifyConnection() throws Exception {
        try (ScriptedServer server = new ScriptedServer()) {
            AuthException error = assertThrows(AuthException.class, () -> service(server).inspectActor(alice, "alice/jobs"));
            assertEquals("APIFY_NOT_CONNECTED", error.getErrorCode());
            assertTrue(server.requests.isEmpty());
        }
    }

    @Test
    void aTokenApifyRejectsIsRefusedAndNothingIsStored() throws Exception {
        try (ScriptedServer server = new ScriptedServer()) {
            server.respond(401, "{\"error\":{\"message\":\"User was not found or authentication token is not valid\"}}");

            AuthException e = assertThrows(AuthException.class, () -> service(server).connect(alice, ALICE_TOKEN));

            assertEquals("APIFY_TOKEN_REJECTED", e.getErrorCode());
            assertTrue(store.credentials.isEmpty());
            assertFalse(e.getMessage().contains(ALICE_TOKEN));
        }
    }

    @Test
    void apifyBeingDownIsReportedDifferentlyFromABadToken() throws Exception {
        try (ScriptedServer server = new ScriptedServer()) {
            server.respond(500, "{\"error\":{\"message\":\"boom\"}}");

            assertEquals("APIFY_UNAVAILABLE", assertThrows(AuthException.class, () -> service(server).connect(alice, ALICE_TOKEN)).getErrorCode());
            assertTrue(store.credentials.isEmpty());
        }
    }

    @Test
    void malformedTokensNeverReachApify() throws Exception {
        try (ScriptedServer server = new ScriptedServer()) {
            for (String bad : new String[]{"", "short", "has a space in it 12345", "line\nbreak1234567", null}) {
                assertEquals("INVALID_APIFY_TOKEN", assertThrows(AuthException.class, () -> service(server).connect(alice, bad)).getErrorCode());
            }
            assertEquals(0, server.requests.size());
        }
    }

    @Test
    void connectingIsRateLimitedSoTheEndpointCannotBeUsedToProbeTokens() throws Exception {
        try (ScriptedServer server = new ScriptedServer()) {
            ApifyCredentialService service = service(server);
            for (int i = 0; i < ApifyCredentialService.MAX_CONNECT_ATTEMPTS_PER_HOUR; i++) {
                server.respond(200, user("alice"));
                service.connect(alice, ALICE_TOKEN);
            }

            AuthException blocked = assertThrows(AuthException.class, () -> service.connect(alice, ALICE_TOKEN));

            assertEquals("TOO_MANY_ATTEMPTS", blocked.getErrorCode());
            assertEquals(ApifyCredentialService.MAX_CONNECT_ATTEMPTS_PER_HOUR, server.requests.size());
        }
    }

    @Test
    void eachUserHasTheirOwnTokenAndNeverGetsAnotherUsers() throws Exception {
        try (ScriptedServer server = new ScriptedServer()) {
            ApifyCredentialService service = service(server);
            server.respond(200, user("alice"));
            server.respond(200, user("bob"));
            service.connect(alice, ALICE_TOKEN);
            service.connect(bob, BOB_TOKEN);

            assertEquals(ALICE_TOKEN, service.token(alice));
            assertEquals(BOB_TOKEN, service.token(bob));
            assertEquals("Bearer " + ALICE_TOKEN, server.requests.get(0).headers().get("authorization"));
            assertEquals("Bearer " + BOB_TOKEN, server.requests.get(1).headers().get("authorization"));
        }
    }

    @Test
    void aCiphertextCopiedToAnotherUsersRowDoesNotDecrypt() throws Exception {
        try (ScriptedServer server = new ScriptedServer()) {
            ApifyCredentialService service = service(server);
            server.respond(200, user("alice"));
            server.respond(200, user("bob"));
            service.connect(alice, ALICE_TOKEN);
            service.connect(bob, BOB_TOKEN);

            store.credentials.get(bob).setEncryptedToken(store.credentials.get(alice).getEncryptedToken());   // an attacker with database access

            assertThrows(SecretCipher.SecretCipherException.class, () -> service.token(bob));
        }
    }

    @Test
    void thereIsNoSharedFallbackAUserWithoutAnOwnTokenSimplyHasNone() throws Exception {
        String[] names = {"APIFY_TOKEN", "apify.token", "jobos.discovery.apify.token", "APIFY_API_TOKEN"};
        try (ScriptedServer server = new ScriptedServer()) {
            for (String name : names) System.setProperty(name, "apify_api_SomeOperatorKey123456");
            try {
                ApifyCredentialService service = service(server);

                assertFalse(service.isConnected(alice));
                assertFalse(service.status(alice).connected());
                assertEquals("APIFY_NOT_CONNECTED", assertThrows(AuthException.class, () -> service.token(alice)).getErrorCode());
            } finally {
                for (String name : names) System.clearProperty(name);
            }
        }
    }

    @Test
    void reconnectingReplacesTheTokenInsteadOfAddingASecondOne() throws Exception {
        try (ScriptedServer server = new ScriptedServer()) {
            ApifyCredentialService service = service(server);
            server.respond(200, user("alice"));
            server.respond(200, user("alice"));
            service.connect(alice, ALICE_TOKEN);

            service.connect(alice, "apify_api_ReplacementToken0001");

            assertEquals(1, store.credentials.size());
            assertEquals("apify_api_ReplacementToken0001", service.token(alice));
            assertTrue(store.audit.stream().anyMatch(e -> e.startsWith("APIFY_CONNECTED") && e.contains("replaced=true")));
        }
    }

    @Test
    void disconnectingRemovesTheTokenAndSwitchesOffEverySourceOfThatUserOnly() throws Exception {
        try (ScriptedServer server = new ScriptedServer()) {
            ApifyCredentialService service = service(server);
            server.respond(200, user("alice"));
            server.respond(200, user("bob"));
            service.connect(alice, ALICE_TOKEN);
            service.connect(bob, BOB_TOKEN);
            DiscoverySource aliceSource = enabledSource(alice);
            DiscoverySource bobSource = enabledSource(bob);

            service.disconnect(alice);

            assertFalse(service.isConnected(alice));
            assertFalse(aliceSource.isEnabled());   // it cannot run without her token
            assertTrue(bobSource.isEnabled());      // untouched
            assertTrue(service.isConnected(bob));
        }
    }

    private DiscoverySource enabledSource(UUID owner) {
        DiscoverySource source = DiscoverySource.builder().id(UUID.randomUUID()).userId(owner).label("s").enabled(true).build();
        store.sources.add(source);
        return source;
    }
}
