package com.jobos.discovery.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.jobos.common.metrics.MetricsService;
import com.jobos.discovery.entity.DiscoverySource;
import com.jobos.discovery.normalize.JobItemMapper;
import com.jobos.discovery.normalize.NormalizedJob;
import com.jobos.jobs.entity.Job;
import com.jobos.jobs.repository.JobRepository;
import com.jobos.jobs.service.JobFingerprint;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Saves a source's scraped items as jobs OWNED by that source's user, so nobody else sees or scores them. An
 * item becomes a job only if it maps cleanly, is not stale, and is not a duplicate - of an earlier import, of
 * another item in the same batch, or of the same posting arriving from a different portal or already public.
 */
@Service
@RequiredArgsConstructor
public class DiscoveredJobImporter {

    /** Postings older than this are not worth a user's attention (when the actor says how old they are). */
    static final Duration MAX_POSTING_AGE = Duration.ofDays(45);
    static final int MAX_RAW_JSON_CHARS = 50_000;

    private final JobRepository jobRepository;
    private final MetricsService metricsService;

    @Transactional
    public ImportResult importItems(DiscoverySource source, List<JsonNode> items) {
        String sourceLabel = "apify:" + source.getPortal().name().toLowerCase();
        Instant now = Instant.now();
        Set<String> seenIds = new HashSet<>();
        Set<String> seenFingerprints = new HashSet<>();
        Map<String, Integer> skipReasons = new LinkedHashMap<>();
        Map<String, Integer> duplicateReasons = new LinkedHashMap<>();
        int created = 0;
        int duplicates = 0;

        for (JsonNode item : items) {
            JobItemMapper.Result result = JobItemMapper.map(item, source.getFieldMapping());
            if (result.skipped()) {
                skipReasons.merge(result.skipReason(), 1, Integer::sum);
                continue;
            }
            NormalizedJob job = result.job();
            String reason = exclusionReason(source, job, now);
            if (reason != null) {
                skipReasons.merge(reason, 1, Integer::sum);
                continue;
            }

            String fingerprint = JobFingerprint.of(job.company(), job.title(), job.location());
            if (!seenIds.add(job.sourceJobId())) {
                duplicates++;
                duplicateReasons.merge("DUPLICATE_SOURCE_ID_IN_BATCH", 1, Integer::sum);
                continue;
            }
            if (!seenFingerprints.add(fingerprint)) {
                duplicates++;
                duplicateReasons.merge("DUPLICATE_FINGERPRINT_IN_BATCH", 1, Integer::sum);
                continue;
            }
            if (jobRepository.findBySourceAndSourceJobIdAndOwnerUserId(sourceLabel, job.sourceJobId(), source.getUserId()).isPresent()) {
                duplicates++;
                duplicateReasons.merge("ALREADY_IMPORTED_FROM_SOURCE", 1, Integer::sum);
                continue;
            }
            if (jobRepository.countVisibleByFingerprint(fingerprint, source.getUserId()) > 0) {
                duplicates++;
                duplicateReasons.merge("ALREADY_VISIBLE_JOB", 1, Integer::sum);
                continue;
            }

            jobRepository.save(Job.builder()
                    .ownerUserId(source.getUserId())
                    .source(sourceLabel)
                    .sourceJobId(job.sourceJobId())
                    .title(job.title())
                    .company(job.company())
                    .location(job.location())
                    .remoteType(job.remoteType())
                    .description(job.description())
                    .applyUrl(job.applyUrl())
                    .rawJson(rawJson(item))
                    .fingerprint(fingerprint)
                    .scrapedAt(now)
                    .createdAt(now)
                    .updatedAt(now)
                    .build());
            metricsService.recordJobIngested(sourceLabel);
            created++;
        }
        int skipped = skipReasons.values().stream().mapToInt(Integer::intValue).sum();
        return new ImportResult(created, duplicates, skipped, skipReasons, duplicateReasons);
    }

    static String exclusionReason(DiscoverySource source, NormalizedJob job, Instant now) {
        if (job.postedAt() != null && job.postedAt().isBefore(now.minus(MAX_POSTING_AGE))) {
            return "EXPIRED";
        }
        JsonNode input = source.getInputJson();
        if (input == null || !input.isObject()) return null;
        Set<String> actualWords = titleWords(job.title());
        boolean hasTitleFilter = false;
        var fields = input.fields();
        while (fields.hasNext()) {
            var entry = fields.next();
            String key = entry.getKey().replace("_", "").replace("-", "").toLowerCase(java.util.Locale.ROOT);
            if (!TITLE_FIELDS.contains(key)) continue;
            boolean freeText = key.startsWith("quer") || key.startsWith("keyword") || key.startsWith("search");
            JsonNode field = entry.getValue();
            for (JsonNode value : field.isArray() ? field : List.of(field)) {
                if (!value.isTextual()) continue;
                for (String alternative : value.textValue().split("[,;\\n]")) {
                    Set<String> requested = titleWords(alternative);
                    if (requested.isEmpty()) continue;
                    if (freeText && java.util.Collections.disjoint(requested, ROLE_WORDS)) continue;
                    hasTitleFilter = true;
                    if (actualWords.containsAll(requested)) return null;
                }
            }
        }
        return hasTitleFilter ? "UNRELATED_TITLE" : null;
    }

    private static final Set<String> TITLE_FIELDS = Set.of("role", "roles", "title", "titles", "jobtitle", "jobtitles",
            "position", "positions", "query", "queries", "keyword", "keywords", "searchterm", "searchterms",
            "searchquery", "searchqueries");

    private static final Set<String> ROLE_WORDS = Set.of("engineer", "developer", "architect",
            "analyst", "scientist", "designer", "manager", "specialist", "coordinator", "consultant",
            "accountant", "administrator", "technician", "recruiter", "director", "sde");

    private static Set<String> titleWords(String title) {
        Set<String> words = new HashSet<>(List.of(title.toLowerCase(java.util.Locale.ROOT)
                .replace("fullstack", "full stack").split("[^\\p{L}\\p{N}+#]+")));
        words.remove("");
        return words;
    }

    /** The original item, for debugging a mapping later - unless it is huge, in which case only the fact is kept. */
    private static JsonNode rawJson(JsonNode item) {
        return item.toString().length() <= MAX_RAW_JSON_CHARS
                ? item
                : JsonNodeFactory.instance.objectNode().put("truncated", true);
    }
}
