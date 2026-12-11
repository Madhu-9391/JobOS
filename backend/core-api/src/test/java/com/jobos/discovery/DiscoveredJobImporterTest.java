package com.jobos.discovery;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobos.common.metrics.MetricsService;
import com.jobos.discovery.entity.DiscoverySource;
import com.jobos.discovery.service.DiscoveredJobImporter;
import com.jobos.discovery.service.ImportResult;
import com.jobos.jobs.entity.Job;
import com.jobos.jobs.repository.JobRepository;
import com.jobos.jobs.service.JobFingerprint;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class DiscoveredJobImporterTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final UUID me = UUID.randomUUID();
    private final UUID someoneElse = UUID.randomUUID();
    private final List<Job> store = new ArrayList<>();
    private final List<String> ingestedMetric = new ArrayList<>();

    static class RecordingMetrics extends MetricsService {
        private final List<String> sink;

        RecordingMetrics(List<String> sink) {
            super((MeterRegistry) null);
            this.sink = sink;
        }

        @Override
        public void recordJobIngested(String source) {
            sink.add(source);
        }
    }

    /** Only what the importer may use. It emulates the two lookups so the tests can check what the IMPORTER decides. */
    private JobRepository repository() {
        return (JobRepository) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{JobRepository.class}, (p, m, a) -> switch (m.getName()) {
            case "save" -> {
                Job job = (Job) a[0];
                if (job.getId() == null) job.setId(UUID.randomUUID());
                store.add(job);
                yield job;
            }
            case "findBySourceAndSourceJobIdAndOwnerUserId" -> store.stream()
                    .filter(j -> j.getSource().equals(a[0]) && j.getSourceJobId().equals(a[1]) && a[2].equals(j.getOwnerUserId()))
                    .findFirst();
            case "countVisibleByFingerprint" -> store.stream()
                    .filter(j -> a[0].equals(j.getFingerprint()) && (j.getOwnerUserId() == null || j.getOwnerUserId().equals(a[1])))
                    .count();
            case "toString" -> "JobRepository(in-memory)";
            case "hashCode" -> 0;
            case "equals" -> p == a[0];
            default -> throw new UnsupportedOperationException(m.getName());
        });
    }

    private DiscoveredJobImporter importer() {
        return new DiscoveredJobImporter(repository(), new RecordingMetrics(ingestedMetric));
    }

    private DiscoverySource source(UUID user, DiscoverySource.Portal portal) {
        return DiscoverySource.builder().id(UUID.randomUUID()).userId(user).portal(portal).label("s").actorId("a~b").build();
    }

    private JsonNode item(String id, String title, String company, String location) throws Exception {
        return mapper.readTree("{\"id\":\"" + id + "\",\"title\":\"" + title + "\",\"company\":\"" + company + "\",\"location\":\"" + location
                + "\",\"description\":\"Do the work.\",\"url\":\"https://example.com/jobs/" + id + "\"}");
    }

    @Test
    void jobsAreCreatedOwnedByTheSourcesUserWithTheirSourceFingerprintAndTimestamps() throws Exception {
        ImportResult result = importer().importItems(source(me, DiscoverySource.Portal.LINKEDIN),
                List.of(item("1", "Engineer", "Acme", "Pune"), item("2", "Designer", "Acme", "Pune")));

        assertEquals(2, result.created());
        assertEquals(0, result.duplicates());
        assertEquals(0, result.skipped());
        assertEquals(2, store.size());
        for (Job job : store) {
            assertEquals(me, job.getOwnerUserId());   // nobody else will see or score these
            assertEquals("apify:linkedin", job.getSource());
            assertEquals(JobFingerprint.of(job.getCompany(), job.getTitle(), job.getLocation()), job.getFingerprint());
            assertNotNull(job.getScrapedAt());
            assertNotNull(job.getCreatedAt());
            assertNotNull(job.getUpdatedAt());
            assertNotNull(job.getRawJson());
        }
        assertEquals(List.of("apify:linkedin", "apify:linkedin"), ingestedMetric);
    }

    @Test
    void nestedDescriptionActorItemFlowsThroughMappingAndPersistence() throws Exception {
        JsonNode actorItem = mapper.readTree("""
                {"id":"naukri-42","title":"Senior Java Developer",
                 "url":"https://www.naukri.com/job-listings-42",
                 "company":{"name":"Acme Systems"},
                 "description":{"full":"Build reliable Java services."},
                 "locations":[{"label":"Bengaluru"}]}""");

        ImportResult result = importer().importItems(source(me, DiscoverySource.Portal.OTHER), List.of(actorItem));

        assertEquals(1, result.created());
        assertEquals(0, result.skipped());
        assertEquals("Acme Systems", store.get(0).getCompany());
        assertEquals("Build reliable Java services.", store.get(0).getDescription());
        assertEquals("Bengaluru", store.get(0).getLocation());
        assertEquals("naukri-42", store.get(0).getSourceJobId());
    }

    @Test
    void badItemsAreSkippedAndCountedByReasonAndEveryItemIsAccountedFor() throws Exception {
        List<JsonNode> items = List.of(
                item("1", "Engineer", "Acme", "Pune"),
                mapper.readTree("{\"company\":\"A\",\"description\":\"d\",\"url\":\"https://example.com/x\"}"),          // no title
                mapper.readTree("{\"title\":\"T\",\"company\":\"A\",\"description\":\"d\",\"url\":\"javascript:alert(1)\"}"),   // bad url
                mapper.readTree("{\"id\":\"9\",\"title\":\"Old\",\"company\":\"A\",\"description\":\"d\",\"url\":\"https://example.com/9\",\"postedAt\":\"2020-01-01\"}"));

        ImportResult result = importer().importItems(source(me, DiscoverySource.Portal.NAUKRI), items);

        assertEquals(1, result.created());
        assertEquals(3, result.skipped());
        assertEquals(1, (int) result.skipReasons().get("MISSING_TITLE"));
        assertEquals(1, (int) result.skipReasons().get("INVALID_URL"));
        assertEquals(1, (int) result.skipReasons().get("EXPIRED"));
        assertEquals(items.size(), result.created() + result.duplicates() + result.skipped());
    }

    @Test
    void theSameItemTwiceInOneBatchAndAnIdenticalPostingUnderAnotherIdAreOneJob() throws Exception {
        ImportResult result = importer().importItems(source(me, DiscoverySource.Portal.WELLFOUND),
                List.of(item("1", "Engineer", "Acme", "Pune"), item("1", "Engineer", "Acme", "Pune"), item("2", "Engineer", "Acme Inc.", "Pune")));

        assertEquals(1, result.created());
        assertEquals(2, result.duplicates());
        assertEquals(1, (int) result.duplicateReasons().get("DUPLICATE_SOURCE_ID_IN_BATCH"));
        assertEquals(1, (int) result.duplicateReasons().get("DUPLICATE_FINGERPRINT_IN_BATCH"));
    }

    @Test
    void runningTheSameSourceAgainCreatesNothingNew() throws Exception {
        DiscoveredJobImporter importer = importer();
        DiscoverySource source = source(me, DiscoverySource.Portal.INSTAHYRE);
        List<JsonNode> items = List.of(item("1", "Engineer", "Acme", "Pune"), item("2", "Designer", "Globex", "Mumbai"));

        assertEquals(2, importer.importItems(source, items).created());
        ImportResult again = importer.importItems(source, items);

        assertEquals(0, again.created());
        assertEquals(2, again.duplicates());
        assertEquals(2, store.size());
    }

    @Test
    void thePostingFromAnotherPortalIsRecognisedAsTheSameJob() throws Exception {
        importer().importItems(source(me, DiscoverySource.Portal.LINKEDIN), List.of(item("li-1", "Senior Engineer", "Acme Pvt Ltd", "Bengaluru, India")));

        ImportResult fromNaukri = importer().importItems(source(me, DiscoverySource.Portal.NAUKRI),
                List.of(item("nk-77", "Senior Engineer", "ACME", "Bangalore")));

        assertEquals(0, fromNaukri.created());
        assertEquals(1, fromNaukri.duplicates());
        assertEquals(1, store.size());
    }

    @Test
    void aPublicJobBoardPostingAlreadyVisibleToTheUserBlocksTheDuplicate() throws Exception {
        store.add(Job.builder().id(UUID.randomUUID()).ownerUserId(null).source("greenhouse").sourceJobId("g1").title("Engineer").company("Acme")
                .location("Pune").fingerprint(JobFingerprint.of("Acme", "Engineer", "Pune")).description("d").applyUrl("https://x.example.com").scrapedAt(Instant.now()).build());

        ImportResult result = importer().importItems(source(me, DiscoverySource.Portal.LINKEDIN), List.of(item("1", "Engineer", "Acme", "Pune")));

        assertEquals(0, result.created());
        assertEquals(1, result.duplicates());
    }

    @Test
    void anotherUsersOwnJobNeverBlocksMine() throws Exception {
        importer().importItems(source(someoneElse, DiscoverySource.Portal.LINKEDIN), List.of(item("1", "Engineer", "Acme", "Pune")));

        ImportResult mine = importer().importItems(source(me, DiscoverySource.Portal.LINKEDIN), List.of(item("1", "Engineer", "Acme", "Pune")));

        assertEquals(1, mine.created());   // same posting, same source, same id - still mine to have
        assertEquals(2, store.size());
        assertEquals(List.of(someoneElse, me), store.stream().map(Job::getOwnerUserId).toList());
    }

    @Test
    void aHugeItemKeepsOnlyTheFactThatItWasTruncatedAndItsDescriptionIsCapped() throws Exception {
        JsonNode huge = mapper.readTree("{\"id\":\"1\",\"title\":\"T\",\"company\":\"A\",\"url\":\"https://example.com/1\",\"description\":\""
                + "word ".repeat(30_000) + "\"}");

        ImportResult result = importer().importItems(source(me, DiscoverySource.Portal.OTHER), List.of(huge));

        assertEquals(1, result.created());
        assertTrue(store.get(0).getRawJson().path("truncated").asBoolean());
        assertEquals(20_000, store.get(0).getDescription().length());
    }

    @Test
    void anEmptyBatchIsFine() {
        ImportResult result = importer().importItems(source(me, DiscoverySource.Portal.OTHER), List.of());

        assertEquals(0, result.created() + result.duplicates() + result.skipped());
        assertTrue(store.isEmpty());
    }
}
