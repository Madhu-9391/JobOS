package com.jobos.jobs;

import com.jobos.common.metrics.MetricsService;
import com.jobos.jobs.entity.Job;
import com.jobos.jobs.repository.JobRepository;
import com.jobos.jobs.service.IngestionProperties;
import com.jobos.jobs.service.JobIngestionService;
import com.jobos.jobs.service.connector.JobSourceConnector;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class JobIngestionServiceTest {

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

    /** Only the two methods the service may use: the public-only duplicate check, and save. Anything else fails loudly. */
    private JobRepository repository() {
        return (JobRepository) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{JobRepository.class}, (p, m, a) -> switch (m.getName()) {
            case "save" -> {
                Job job = (Job) a[0];
                if (job.getId() == null) job.setId(UUID.randomUUID());
                store.add(job);
                yield job;
            }
            case "findBySourceAndSourceJobIdAndOwnerUserIdIsNull" -> store.stream()
                    .filter(j -> j.getOwnerUserId() == null && j.getSource().equals(a[0]) && j.getSourceJobId().equals(a[1]))
                    .findFirst();
            case "toString" -> "JobRepository(in-memory)";
            case "hashCode" -> 0;
            case "equals" -> p == a[0];
            default -> throw new UnsupportedOperationException(m.getName());
        });
    }

    private static Job job(String sourceJobId, String company, String title, String location) {
        return Job.builder().source("fake").sourceJobId(sourceJobId).company(company).title(title).location(location)
                .description("d").applyUrl("https://example.com/" + sourceJobId).scrapedAt(Instant.now()).build();
    }

    private JobIngestionService service(List<Job> fromConnector) {
        JobSourceConnector connector = new JobSourceConnector() {
            @Override public String sourceName() { return "fake"; }
            @Override public List<Job> fetchJobs(String boardIdentifier) { return fromConnector; }
        };
        IngestionProperties properties = new IngestionProperties();
        properties.setBoards(Map.of("fake", List.of("board-1")));
        return new JobIngestionService(List.of(connector), repository(), properties, new RecordingMetrics(ingestedMetric));
    }

    @Test
    void newBoardJobsAreStoredPublicWithAFingerprint() {
        int inserted = service(List.of(job("1", "Acme", "Engineer", "Pune"), job("2", "Acme", "Designer", "Pune"))).ingestAll();

        assertEquals(2, inserted);
        assertTrue(store.stream().allMatch(j -> j.getOwnerUserId() == null));
        assertTrue(store.stream().allMatch(j -> j.getFingerprint() != null && j.getFingerprint().length() == 32));
        assertEquals(List.of("fake", "fake"), ingestedMetric);
    }

    @Test
    void aSecondRunInsertsNothingBecauseThePostingsAreAlreadyKnown() {
        JobIngestionService service = service(List.of(job("1", "Acme", "Engineer", "Pune")));

        assertEquals(1, service.ingestAll());
        assertEquals(0, service.ingestAll());
        assertEquals(1, store.size());
    }

    @Test
    void aJobSomeoneOwnsNeverBlocksThePublicPostingWithTheSameId() {
        Job owned = job("1", "Acme", "Engineer", "Pune");
        owned.setOwnerUserId(UUID.randomUUID());
        store.add(owned);

        int inserted = service(List.of(job("1", "Acme", "Engineer", "Pune"))).ingestAll();

        assertEquals(1, inserted);   // the public duplicate check ignores owned jobs
        assertEquals(2, store.size());
    }

    @Test
    void aPastedJobBelongsToItsCreatorAlone() {
        UUID me = UUID.randomUUID();

        Job pasted = service(List.of()).ingestManual(me, "Backend Engineer", "Acme", "Build things", "https://example.com/apply");

        assertEquals(me, pasted.getOwnerUserId());   // this used to be null, i.e. visible to and scored for everyone
        assertEquals("manual", pasted.getSource());
        assertNotNull(pasted.getFingerprint());
        assertTrue(pasted.getRawJson().isObject());
        assertEquals(1, store.size());
    }

    @Test
    void twoUsersPastingTheSamePostingGetTwoSeparateJobs() {
        JobIngestionService service = service(List.of());
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();

        Job a = service.ingestManual(first, "Engineer", "Acme", "d", "https://example.com/1");
        Job b = service.ingestManual(second, "Engineer", "Acme", "d", "https://example.com/1");

        assertNotEquals(a.getId(), b.getId());
        assertEquals(first, a.getOwnerUserId());
        assertEquals(second, b.getOwnerUserId());
    }
}
