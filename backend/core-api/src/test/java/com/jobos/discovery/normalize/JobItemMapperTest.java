package com.jobos.discovery.normalize;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobos.jobs.entity.Job;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The sample items below follow the conventional field names such actors tend to use. They are illustrative,
 * NOT captured from any real actor - which is why the mapping can be overridden per source and previewed.
 */
class JobItemMapperTest {

    private static final Instant NOW = Instant.parse("2026-11-05T12:00:00Z");
    private final ObjectMapper mapper = new ObjectMapper();

    private JsonNode json(String text) throws Exception {
        return mapper.readTree(text);
    }

    private JobItemMapper.Result map(String item) throws Exception {
        return JobItemMapper.map(json(item), null, NOW);
    }

    @Test
    void aLinkedInStyleItemIsMappedAndItsUrlCleaned() throws Exception {
        NormalizedJob job = map("""
                {"id":"3912345678","title":"Senior Backend Engineer","companyName":"Acme Technologies Pvt Ltd",
                 "location":"Bengaluru, Karnataka, India","descriptionText":"Build and run services.",
                 "jobUrl":"https://www.linkedin.com/jobs/view/3912345678/?trackingId=zz","postedAt":"2026-10-30"}""").job();

        assertEquals("3912345678", job.sourceJobId());
        assertEquals("Senior Backend Engineer", job.title());
        assertEquals("Acme Technologies Pvt Ltd", job.company());
        assertEquals("Bengaluru, Karnataka, India", job.location());
        assertEquals("https://www.linkedin.com/jobs/view/3912345678", job.applyUrl());
        assertEquals(Instant.parse("2026-10-30T00:00:00Z"), job.postedAt());
        assertNull(job.remoteType());   // unknown is not guessed
    }

    @Test
    void aNaukriStyleItemWithHtmlAListOfLocationsAndARelativeDateIsMapped() throws Exception {
        NormalizedJob job = map("""
                {"jobId":"230101900123","title":"Java Developer","company":"Foo Systems","locations":["Pune","Mumbai"],
                 "description":"<p>Strong in <b>Java</b></p><ul><li>Spring</li></ul>",
                 "url":"https://www.naukri.com/job-listings-java-developer-foo-systems-pune-230101900123",
                 "postedDate":"3 days ago","salary":"10-15 Lacs PA"}""").job();

        assertEquals("Pune, Mumbai", job.location());
        assertTrue(job.description().contains("Strong in Java"));
        assertTrue(job.description().contains("- Spring"));
        assertFalse(job.description().contains("<"));
        assertEquals(NOW.minusSeconds(3 * 24 * 3600), job.postedAt());
        assertEquals("10-15 Lacs PA", job.salaryText());
    }

    @Test
    void aWellfoundStyleItemWithANestedCompanyAndARemoteFlagIsMapped() throws Exception {
        NormalizedJob job = map("""
                {"role":"Founding Engineer","company":{"name":"StartCo","slug":"startco"},"remote":true,
                 "description":"Join us early.","applyUrl":"https://wellfound.com/jobs/12345-founding-engineer"}""").job();

        assertEquals("Founding Engineer", job.title());
        assertEquals("StartCo", job.company());
        assertEquals(Job.RemoteType.REMOTE, job.remoteType());
    }

    @Test
    void actualNaukriActorShapeMapsNestedDescriptionCompanyAndLocationWithoutActorSpecificConfig() throws Exception {
        JsonNode item = json("""
                {"id":"naukri-123","title":"Senior Java Developer",
                 "url":"https://www.naukri.com/job-listings-123",
                 "company":{"id":42,"name":"Acme Systems"},
                 "description":{"full":"Build reliable Java services.","short":"Java services"},
                 "createdDate":1793786400000,
                 "locations":[{"label":"Bengaluru"}],
                 "salary":{"label":"20-30 LPA"}}""");

        JobItemMapper.Result result = JobItemMapper.map(item, null, NOW);
        assertFalse(result.skipped(), result.skipReason());
        assertEquals("naukri-123", result.job().sourceJobId());
        assertEquals("Acme Systems", result.job().company());
        assertEquals("Build reliable Java services.", result.job().description());
        assertEquals("Bengaluru", result.job().location());
        assertEquals("20-30 LPA", result.job().salaryText());

        var suggestions = FieldMappingDetector.suggest(java.util.List.of(item));
        assertEquals("company.name", suggestions.get("company").path());
        assertEquals("description.full", suggestions.get("description").path());
        assertEquals("url", suggestions.get("applyUrl").path());
    }

    @Test
    void semanticDetectionSupportsOtherActorNamingAndNestedShapes() throws Exception {
        JsonNode item = json("""
                {"jobDetails":{"positionName":"Platform Engineer","fullDescription":"Operate cloud systems."},
                 "organization":{"displayName":"Example Corp"},
                 "applicationUrl":{"href":"https://jobs.example.com/123"}}""");

        JobItemMapper.Result result = JobItemMapper.map(item, null, NOW);
        assertFalse(result.skipped(), result.skipReason());
        assertEquals("Platform Engineer", result.job().title());
        assertEquals("Example Corp", result.job().company());
        assertEquals("Operate cloud systems.", result.job().description());
        assertEquals("https://jobs.example.com/123", result.job().applyUrl());
    }

    @Test
    void anExplicitFieldMappingBeatsAutomaticDetectionAndUnderstandsPaths() throws Exception {
        JsonNode mapping = json("{\"title\":\"positionTitle\",\"company\":\"org.label\",\"description\":\"body\",\"applyUrl\":\"links[1]\",\"location\":\"where.city\"}");
        JsonNode item = json("""
                {"positionTitle":"Data Engineer","title":"IGNORED","org":{"label":"Globex"},"body":"Pipelines and warehouses.",
                 "links":["https://example.com/a","https://example.com/jobs/9"],"where":{"city":"Pune"}}""");

        NormalizedJob job = JobItemMapper.map(item, mapping, NOW).job();

        assertEquals("Data Engineer", job.title());
        assertEquals("Globex", job.company());
        assertEquals("https://example.com/jobs/9", job.applyUrl());
        assertEquals("Pune", job.location());
    }

    @Test
    void fieldNamesAreMatchedCaseInsensitivelyAndTheFirstNonEmptyCandidateWins() throws Exception {
        NormalizedJob job = map("""
                {"JobTitle":"QA Engineer","COMPANYNAME":"Initech","description":"","descriptionHtml":"<p>Real text</p>","URL":"https://example.com/q"}""").job();

        assertEquals("QA Engineer", job.title());
        assertEquals("Initech", job.company());
        assertEquals("Real text", job.description());
    }

    @Test
    void itemsThatCannotBecomeAJobAreSkippedWithTheReason() throws Exception {
        assertEquals(JobItemMapper.MISSING_TITLE, map("{\"company\":\"A\",\"description\":\"d\",\"url\":\"https://example.com/x\"}").skipReason());
        assertEquals(JobItemMapper.MISSING_COMPANY, map("{\"title\":\"T\",\"description\":\"d\",\"url\":\"https://example.com/x\"}").skipReason());
        assertEquals(JobItemMapper.MISSING_DESCRIPTION, map("{\"title\":\"T\",\"company\":\"A\",\"url\":\"https://example.com/x\"}").skipReason());
        assertEquals(JobItemMapper.INVALID_URL, map("{\"title\":\"T\",\"company\":\"A\",\"description\":\"d\"}").skipReason());
        assertEquals(JobItemMapper.INVALID_URL, map("{\"title\":\"T\",\"company\":\"A\",\"description\":\"d\",\"url\":\"javascript:alert(1)\"}").skipReason());
        assertEquals(JobItemMapper.INVALID_URL, map("{\"title\":\"T\",\"company\":\"A\",\"description\":\"d\",\"url\":\"http://core-api:8080/actuator\"}").skipReason());
        assertTrue(JobItemMapper.map(json("[1,2]"), null, NOW).skipped());
        assertTrue(JobItemMapper.map(null, null, NOW).skipped());
    }

    @Test
    void anItemWithoutAUsableIdGetsAStableOneDerivedFromItsCanonicalUrl() throws Exception {
        String base = "\"title\":\"T\",\"company\":\"A\",\"description\":\"d\"";
        String first = map("{" + base + ",\"url\":\"https://example.com/jobs/1?utm_source=a\"}").job().sourceJobId();
        String again = map("{" + base + ",\"url\":\"https://example.com/jobs/1/?refId=b\"}").job().sourceJobId();

        assertTrue(first.startsWith("u-"));
        assertEquals(first, again);   // tracking noise does not change the identity
        assertNotEquals(first, map("{" + base + ",\"url\":\"https://example.com/jobs/2\"}").job().sourceJobId());
        // ids with spaces or absurd length are not trusted either
        assertTrue(map("{" + base + ",\"id\":\"has space\",\"url\":\"https://example.com/jobs/1\"}").job().sourceJobId().startsWith("u-"));
        assertTrue(map("{" + base + ",\"id\":\"" + "9".repeat(300) + "\",\"url\":\"https://example.com/jobs/1\"}").job().sourceJobId().startsWith("u-"));
    }

    @Test
    void datesAreUnderstoodInTheCommonShapesAndGarbageIsNull() throws Exception {
        assertEquals(Instant.parse("2026-10-30T10:15:30Z"), JobItemMapper.parseDate(json("\"2026-10-30T10:15:30Z\""), NOW));
        assertEquals(Instant.parse("2026-10-30T10:15:30Z"), JobItemMapper.parseDate(json("\"2026-10-30T15:45:30+05:30\""), NOW));
        assertEquals(Instant.parse("2026-10-30T00:00:00Z"), JobItemMapper.parseDate(json("\"2026-10-30\""), NOW));
        assertEquals(Instant.ofEpochSecond(1_700_000_000L), JobItemMapper.parseDate(json("1700000000"), NOW));
        assertEquals(Instant.ofEpochMilli(1_700_000_000_000L), JobItemMapper.parseDate(json("1700000000000"), NOW));
        assertEquals(NOW.minusSeconds(2 * 3600), JobItemMapper.parseDate(json("\"2 hours ago\""), NOW));
        assertEquals(NOW.minusSeconds(14 * 24 * 3600), JobItemMapper.parseDate(json("\"2 weeks ago\""), NOW));
        assertEquals(NOW, JobItemMapper.parseDate(json("\"Just now\""), NOW));
        assertNull(JobItemMapper.parseDate(json("\"sometime soon\""), NOW));
        assertNull(JobItemMapper.parseDate(json("null"), NOW));
        assertNull(JobItemMapper.parseDate(null, NOW));
    }

    @Test
    void remoteWorkIsOnlyReadFromTheLocationTheTitleOrAnExplicitFlag() throws Exception {
        String rest = ",\"company\":\"A\",\"url\":\"https://example.com/x\"";
        assertEquals(Job.RemoteType.REMOTE, map("{\"title\":\"T\",\"location\":\"Remote - India\",\"description\":\"d\"" + rest + "}").job().remoteType());
        assertEquals(Job.RemoteType.REMOTE, map("{\"title\":\"Remote Engineer\",\"description\":\"d\"" + rest + "}").job().remoteType());
        assertEquals(Job.RemoteType.HYBRID, map("{\"title\":\"T\",\"location\":\"Pune (Hybrid)\",\"description\":\"d\"" + rest + "}").job().remoteType());
        // a passing mention deep in the description proves nothing
        assertNull(map("{\"title\":\"T\",\"location\":\"Pune\",\"description\":\"Occasionally we work remote on Fridays\"" + rest + "}").job().remoteType());
    }

    @Test
    void overlongFieldsAreCutAndWhitespaceCollapsedSoTheyFitTheirColumns() throws Exception {
        NormalizedJob job = map("{\"title\":\"  Senior \\n  Engineer " + "x".repeat(700) + "\",\"company\":\"" + "c".repeat(400)
                + "\",\"description\":\"" + "d ".repeat(30_000) + "\",\"url\":\"https://example.com/x\"}").job();

        assertEquals(500, job.title().length());
        assertTrue(job.title().startsWith("Senior Engineer"));
        assertEquals(255, job.company().length());
        assertEquals(JobItemMapper.MAX_DESCRIPTION_CHARS, job.description().length());
    }

    @Test
    void pathsIntoNestedDataAndListsAreResolved() throws Exception {
        JsonNode root = json("{\"a\":{\"b\":[{\"c\":\"deep\"},{\"c\":\"other\"}]},\"list\":[\"x\",\"y\"],\"m\":[[1,2],[3,4]]}");

        assertEquals("deep", JobItemMapper.at(root, "a.b[0].c").asText());
        assertEquals("other", JobItemMapper.at(root, "a.b[1].c").asText());
        assertEquals("y", JobItemMapper.at(root, "list[1]").asText());
        assertEquals(4, JobItemMapper.at(root, "m[1][1]").asInt());
        assertNull(JobItemMapper.at(root, "a.nope"));
        assertNull(JobItemMapper.at(root, "list[9]"));
    }
}
