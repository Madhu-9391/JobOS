package com.jobos.discovery.apify;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobos.aiprovider.testsupport.ScriptedServer;
import com.jobos.discovery.apify.ApifyException.Kind;
import com.jobos.discovery.properties.ApifyProperties;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** The Apify client against a real HTTP server on localhost: what actually goes over the wire, and how failures are handled. */
class ApifyClientTest {

    private static final String TOKEN = "apify_api_TestToken1234567890";
    private final ObjectMapper mapper = new ObjectMapper();

    private ApifyClient client(ScriptedServer server) {
        ApifyProperties props = new ApifyProperties();
        props.setBaseUrl(server.baseUrl());
        props.setTimeoutSeconds(5);
        return new ApifyClient(new ApifyHttp(mapper, props), props, mapper);
    }

    private static String run(String status) {
        return "{\"data\":{\"id\":\"run12345\",\"status\":\"" + status + "\",\"defaultDatasetId\":\"ds123456\",\"usageTotalUsd\":0.0123,\"statusMessage\":\"msg\"}}";
    }

    @Test
    void provisionsPrivateSourceFilesOnceAndReusesSuccessfulBuild() throws Exception {
        String details = "{\"data\":{\"id\":\"actor123\",\"isPublic\":false,\"description\":\"JobOS private discovery actor for public Greenhouse boards.\"}}";
        try (ScriptedServer server = new ScriptedServer()) {
            server.respond(200, "{\"data\":{\"username\":\"alice\"}}");
            server.respond(404, "{}");
            server.respond(201, details);
            server.respond(200, "{\"data\":{\"items\":[]}}");
            server.respond(201, "{\"data\":{\"id\":\"build123\",\"status\":\"READY\"}}");
            ApifyClient api = client(server);
            assertEquals("READY", api.ensureFallback(TOKEN).status());
            var spec = mapper.readTree(server.requests.get(2).body());
            assertFalse(spec.get("isPublic").asBoolean());
            assertEquals(5, spec.at("/versions/0/sourceFiles").size());
            assertEquals("/v2/acts/actor123/builds?version=0.1", server.requests.get(4).uri());
            server.respond(200, "{\"data\":{\"username\":\"alice\"}}");
            server.respond(200, details);
            server.respond(200, "{\"data\":{\"items\":[{\"id\":\"build123\",\"status\":\"SUCCEEDED\"}]}}");
            assertEquals("SUCCEEDED", api.ensureFallback(TOKEN).status());
            assertEquals(8, server.requests.size());
        }
    }

    @Test
    void whoAmIReadsTheUsernameAndSendsTheTokenAsABearerHeader() throws Exception {
        try (ScriptedServer server = new ScriptedServer()) {
            server.respond(200, "{\"data\":{\"username\":\"alice\"}}");

            assertEquals("alice", client(server).whoAmI(TOKEN));

            ScriptedServer.Request request = server.requests.get(0);
            assertEquals("/v2/users/me", request.uri());
            assertEquals("Bearer " + TOKEN, request.headers().get("authorization"));
        }
    }

    @Test
    void searchesApifyStoreUsingCurrentResponseFieldsAndEncodesTheQuery() throws Exception {
        try (ScriptedServer server = new ScriptedServer()) {
            server.respond(200, """
                    {"data":{"items":[
                      {"id":"storeActor123456","username":"valig","name":"naukri-jobs-scraper",
                       "title":"Naukri Jobs Scraper","description":"Collect public job listings",
                       "readmeSummary":"Search Naukri job postings","isVerified":true,"notice":"NONE",
                       "stats":{"actorReviewRating":4.8,"actorReviewCount":125,"totalUsers":8200},
                       "currentPricingInfo":{"pricingModel":"FREE"},"url":"https://apify.com/valig/naukri-jobs-scraper"},
                      {"id":"broken","username":"","name":"ignored"},
                      {"id":"unsafe","username":"attacker","name":"test-actor","url":"javascript:alert(1)",
                       "currentPricingInfo":{"pricingModel":"PAY_PER_EVENT"}}
                    ],"total":1,"count":1,"offset":0,"limit":12,"desc":false}}
                    """);

            List<ApifyClient.ApifyActorStoreResult> results = client(server).searchStore(TOKEN, "Naukri jobs India", 12);

            assertEquals(2, results.size());
            var actor = results.get(0);
            assertEquals("valig~naukri-jobs-scraper", actor.actorId());
            assertEquals("Naukri Jobs Scraper", actor.title());
            assertTrue(actor.verified());
            assertEquals(4.8, actor.rating());
            assertEquals(125, actor.reviewCount());
            assertEquals(8200L, actor.totalUsers());
            assertEquals("FREE", actor.pricingModel());
            assertEquals("https://apify.com/valig/naukri-jobs-scraper", actor.storeUrl());
            assertEquals("", results.get(1).storeUrl(), "non-Apify or non-HTTPS Store URLs must not become clickable links");
            assertEquals("/v2/store?search=Naukri+jobs+India&limit=12", server.requests.get(0).uri());
            assertEquals("Bearer " + TOKEN, server.requests.get(0).headers().get("authorization"));
            assertFalse(server.requests.get(0).uri().contains(TOKEN));
        }
    }

    @Test
    void storeSearchBoundsResultsAndRejectsInvalidQueriesBeforeNetworkCalls() throws Exception {
        try (ScriptedServer server = new ScriptedServer()) {
            server.respond(200, "{\"data\":{\"items\":[]}}");
            ApifyClient apify = client(server);
            assertTrue(apify.searchStore(TOKEN, "job", 500).isEmpty());
            assertEquals("/v2/store?search=job&limit=20", server.requests.get(0).uri());
            assertThrows(IllegalArgumentException.class, () -> apify.searchStore(TOKEN, " ", 10));
            assertThrows(IllegalArgumentException.class, () -> apify.searchStore(TOKEN, "a".repeat(101), 10));
            assertEquals(1, server.requests.size());
        }
    }

    @Test
    void inspectActorReadsSafeMetadataExampleInputAndCanonicalBuildInputSchema() throws Exception {
        try (ScriptedServer server = new ScriptedServer()) {
            server.respond(200, """
                    {"data":{"id":"actor123456","name":"jobs-scraper","username":"alice",
                     "title":"Jobs Scraper","description":"Finds jobs","isDeprecated":false,
                     "exampleRunInput":{"body":"{\\\"keywords\\\":[\\\"Java\\\"],\\\"maxItems\\\":20}","contentType":"application/json"},
                     "taggedBuilds":{"latest":{"buildId":"build123456","buildNumber":"1.2.0"}},
                     "deploymentKey":"must-never-be-returned"}}
                    """);
            server.respond(200, """
                    {"data":{"buildNumber":"1.2.0","actorDefinition":{"input":{
                      "type":"object","required":["keywords"],"properties":{
                        "keywords":{"type":"array","title":"Keywords","items":{"type":"string"}},
                        "maxItems":{"type":"integer","minimum":1,"maximum":100}
                      }}}}}
                    """);

            ApifyClient.ApifyActorInspection result = client(server).inspectActor(TOKEN, "alice/jobs-scraper");

            assertEquals("alice~jobs-scraper", result.actorId());
            assertEquals("Jobs Scraper", result.title());
            assertEquals("1.2.0", result.buildNumber());
            assertTrue(result.schemaAvailable());
            assertEquals("array", result.inputSchema().path("properties").path("keywords").path("type").asText());
            assertEquals("Java", result.exampleInput().path("keywords").get(0).asText());
            assertEquals("/v2/acts/alice~jobs-scraper", server.requests.get(0).uri());
            assertEquals("/v2/actor-builds/build123456", server.requests.get(1).uri());
            assertFalse(result.toString().contains("must-never-be-returned"));
            assertTrue(server.requests.stream().allMatch(request ->
                    ("Bearer " + TOKEN).equals(request.headers().get("authorization"))));
        }
    }

    @Test
    void inspectActorWorksWhenNoSchemaIsPublishedAndUsesEmptyInputSafely() throws Exception {
        try (ScriptedServer server = new ScriptedServer()) {
            server.respond(200, """
                    {"data":{"id":"actor123456","name":"simple","username":"alice",
                     "isDeprecated":true,"exampleRunInput":{"body":"not-json"},"taggedBuilds":{}}}
                    """);

            ApifyClient.ApifyActorInspection result = client(server).inspectActor(TOKEN, "alice/simple");

            assertFalse(result.schemaAvailable());
            assertTrue(result.deprecated());
            assertTrue(result.exampleInput().isObject());
            assertEquals(1, server.requests.size());
        }
    }

    @Test
    void startRunPostsTheInputWithTheCapsAndParsesTheRun() throws Exception {
        try (ScriptedServer server = new ScriptedServer()) {
            server.respond(201, run("READY"));
            JsonNode input = mapper.readTree("{\"keywords\":\"java developer\",\"location\":\"Bengaluru\"}");

            ApifyRun started = client(server).startRun(TOKEN, "someone/jobs-scraper", input, 50);

            assertEquals("run12345", started.id());
            assertEquals("ds123456", started.datasetId());
            assertEquals(0.0123, started.costUsd());
            assertFalse(started.isTerminal());
            ScriptedServer.Request request = server.requests.get(0);
            assertEquals("/v2/acts/someone~jobs-scraper/runs?maxItems=50&timeout=900", request.uri());   // "user/actor" becomes "user~actor"
            assertEquals(input, mapper.readTree(request.body()));
        }
    }

    @Test
    void theTokenTravelsOnlyInTheAuthorizationHeaderNeverInTheUrlOrBody() throws Exception {
        try (ScriptedServer server = new ScriptedServer()) {
            server.respond(200, "{\"data\":{\"username\":\"alice\"}}");
            server.respond(201, run("READY"));
            server.respond(200, "[]");
            ApifyClient client = client(server);

            client.whoAmI(TOKEN);
            client.startRun(TOKEN, "a~b", mapper.createObjectNode(), 5);
            client.fetchItems(TOKEN, "ds123456", 0, 10);

            for (ScriptedServer.Request request : server.requests) {
                assertFalse(request.uri().contains(TOKEN));
                assertFalse(request.body().contains(TOKEN));
                assertEquals("Bearer " + TOKEN, request.headers().get("authorization"));
            }
        }
    }

    @Test
    void aBadActorOrRunIdIsRejectedBeforeAnyRequestIsMade() throws Exception {
        try (ScriptedServer server = new ScriptedServer()) {
            ApifyClient client = client(server);
            for (String bad : new String[]{"../x", "..", ".", "a~..", ".hidden~x", "-lead~x", "a b", "", "a~b~c", "a/b/c", "x?y=1", "x#frag", "x%2e%2e"}) {
                assertThrows(IllegalArgumentException.class, () -> client.startRun(TOKEN, bad, mapper.createObjectNode(), 5));
            }
            assertThrows(IllegalArgumentException.class, () -> client.getRun(TOKEN, "../etc"));
            assertThrows(IllegalArgumentException.class, () -> client.fetchItems(TOKEN, "bad id", 0, 10));
            assertEquals(0, server.requests.size());
        }
    }

    @Test
    void theStoreFormOfAnActorIdIsNormalisedToTheApiForm() {
        assertEquals("user~actor", ApifyClient.normalizeActorId("user/actor"));
        assertEquals("user~actor", ApifyClient.normalizeActorId("  user~actor "));
        assertEquals("HDSasDasz78YcAPEB", ApifyClient.normalizeActorId("HDSasDasz78YcAPEB"));
    }

    @Test
    void runStatusesAreParsedAndTerminalStatesRecognisedIncludingApifysSpellingOfTimedOut() throws Exception {
        try (ScriptedServer server = new ScriptedServer()) {
            ApifyClient client = client(server);
            boolean[] terminal = {false, false, true, true, true, true};
            String[] statuses = {"READY", "RUNNING", "SUCCEEDED", "FAILED", "ABORTED", "TIMED-OUT"};
            for (int i = 0; i < statuses.length; i++) {
                server.respond(200, run(statuses[i]));
                ApifyRun r = client.getRun(TOKEN, "run12345");
                assertEquals(terminal[i], r.isTerminal(), statuses[i]);
                assertEquals("SUCCEEDED".equals(statuses[i]), r.succeeded());
            }
        }
    }

    @Test
    void fetchItemsReturnsTheRawItemsAndRequestsTheRightPage() throws Exception {
        try (ScriptedServer server = new ScriptedServer()) {
            server.respond(200, "[{\"title\":\"A\"},{\"title\":\"B\"}]");

            List<JsonNode> items = client(server).fetchItems(TOKEN, "ds123456", 100, 100);

            assertEquals(2, items.size());
            assertEquals("B", items.get(1).get("title").asText());
            assertEquals("/v2/datasets/ds123456/items?format=json&clean=true&offset=100&limit=100", server.requests.get(0).uri());
        }
    }

    @Test
    void pageSizeAndOffsetAreBounded() throws Exception {
        try (ScriptedServer server = new ScriptedServer()) {
            ApifyClient client = client(server);
            assertThrows(IllegalArgumentException.class, () -> client.fetchItems(TOKEN, "ds123456", 0, 101));
            assertThrows(IllegalArgumentException.class, () -> client.fetchItems(TOKEN, "ds123456", -1, 10));
            assertThrows(IllegalArgumentException.class, () -> client.fetchItems(TOKEN, "ds123456", 0, 0));
        }
    }

    @Test
    void aDatasetThatIsNotAListIsABadResponse() throws Exception {
        try (ScriptedServer server = new ScriptedServer()) {
            server.respond(200, "{\"oops\":true}");
            assertEquals(Kind.BAD_RESPONSE, assertThrows(ApifyException.class, () -> client(server).fetchItems(TOKEN, "ds123456", 0, 10)).getKind());
        }
    }

    @Test
    void abortingARunPostsToItsAbortEndpointAndToleratesAnEmptyAnswer() throws Exception {
        try (ScriptedServer server = new ScriptedServer()) {
            server.respond(204, "");

            client(server).abortRun(TOKEN, "run12345");

            assertEquals("/v2/actor-runs/run12345/abort", server.requests.get(0).uri());
        }
    }

    @Test
    void httpFailuresAreClassified() throws Exception {
        int[] statuses = {401, 403, 402, 429, 404, 400, 422, 500, 503};
        Kind[] expected = {Kind.AUTH, Kind.AUTH, Kind.QUOTA, Kind.QUOTA, Kind.NOT_FOUND, Kind.INVALID_REQUEST, Kind.INVALID_REQUEST, Kind.PROVIDER_ERROR, Kind.PROVIDER_ERROR};
        try (ScriptedServer server = new ScriptedServer()) {
            ApifyClient client = client(server);
            for (int i = 0; i < statuses.length; i++) {
                server.respond(statuses[i], "{\"error\":{\"type\":\"x\",\"message\":\"nope\"}}");
                ApifyException e = assertThrows(ApifyException.class, () -> client.getRun(TOKEN, "run12345"));
                assertEquals(expected[i], e.getKind());
                assertTrue(e.getMessage().contains("HTTP " + statuses[i]));
            }
        }
    }

    @Test
    void errorMessagesNeverContainTheTokenEvenIfApifyEchoesIt() throws Exception {
        try (ScriptedServer server = new ScriptedServer()) {
            server.respond(401, "{\"error\":{\"message\":\"Invalid token " + TOKEN + " (also apify_api_AnotherSecretValue99 seen)\"}}");

            ApifyException e = assertThrows(ApifyException.class, () -> client(server).whoAmI(TOKEN));

            assertFalse(e.getMessage().contains(TOKEN));
            assertFalse(e.getMessage().contains("AnotherSecretValue99"));
            assertTrue(e.getMessage().contains("[redacted]"));
        }
    }

    @Test
    void aNonJsonBodyAndARedirectAreHandledSafely() throws Exception {
        try (ScriptedServer server = new ScriptedServer()) {
            server.respond(200, "<html>gateway</html>");
            assertEquals(Kind.BAD_RESPONSE, assertThrows(ApifyException.class, () -> client(server).whoAmI(TOKEN)).getKind());

            server.redirectTo = "/somewhere-else";
            int before = server.requests.size();
            ApifyException e = assertThrows(ApifyException.class, () -> client(server).whoAmI(TOKEN));
            assertTrue(e.getMessage().contains("HTTP 302"));
            assertEquals(before + 1, server.requests.size());   // never followed
        }
    }

    @Test
    void anUnreachableApifyAndASlowOneAreReportedAsSuch() throws Exception {
        String dead;
        try (ScriptedServer gone = new ScriptedServer()) {
            dead = gone.baseUrl();
        }
        ApifyProperties props = new ApifyProperties();
        props.setBaseUrl(dead);
        props.setTimeoutSeconds(5);
        ApifyClient unreachable = new ApifyClient(new ApifyHttp(mapper, props), props, mapper);
        assertEquals(Kind.UNREACHABLE, assertThrows(ApifyException.class, () -> unreachable.whoAmI(TOKEN)).getKind());

        try (ScriptedServer slow = new ScriptedServer()) {
            slow.delayMillis = 3000;
            ApifyProperties fast = new ApifyProperties();
            fast.setBaseUrl(slow.baseUrl());
            fast.setTimeoutSeconds(1);
            ApifyClient impatient = new ApifyClient(new ApifyHttp(mapper, fast), fast, mapper);
            assertEquals(Kind.TIMEOUT, assertThrows(ApifyException.class, () -> impatient.whoAmI(TOKEN)).getKind());
        }
    }
}
