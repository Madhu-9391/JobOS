package com.jobos.discovery.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobos.discovery.entity.DiscoverySource;
import com.jobos.discovery.normalize.NormalizedJob;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DiscoveryTitleFilterTest {
    private String reason(String input, String title) throws Exception {
        var source = DiscoverySource.builder().inputJson(new ObjectMapper().readTree(input)).build();
        var job = new NormalizedJob("1", title, "Company", "", "", "", null, null, "");
        return DiscoveredJobImporter.exclusionReason(source, job, Instant.now());
    }

    @Test
    void matchesAnySelectedTitleUsingCompleteWords() throws Exception {
        String input = "{\"jobTitles\":[\"Java Developer\",\"Full Stack Developer\"]}";
        assertNull(reason(input, "Junior Java Backend Developer"));
        assertNull(reason(input, "Senior Full-Stack Developer"));
        assertEquals("UNRELATED_TITLE", reason(input, "JavaScript Developer"));
        assertEquals("UNRELATED_TITLE", reason(input, "Sales Manager"));
    }

    @Test
    void filtersSnakeCaseAndSearchQueryActors() throws Exception {
        for (String field : java.util.List.of("job_titles", "searchQuery", "position")) {
            String input = new ObjectMapper().createObjectNode().put(field, "Java Developer").toString();
            assertEquals("UNRELATED_TITLE", reason(input, "Sales Manager"));
            assertNull(reason(input, "Junior Java Developer"));
        }
    }

    @Test
    void freeTextKeywordSearchDoesNotRequireKeywordsInTitle() throws Exception {
        assertNull(reason("{\"keywords\":\"Spring Boot\"}", "Java Developer"));
    }

    @Test
    void handlesActorRoleSlugsAndCommaSeparatedSearchInputs() throws Exception {
        String input = "{\"roles\":[\"software-engineer\"],\"query\":\"Java Developer, Backend Engineer\"}";
        assertNull(reason(input, "Backend Engineer II"));
        assertNull(reason(input, "Junior Software Engineer"));
        assertEquals("UNRELATED_TITLE", reason(input, "Sales Manager"));
        assertEquals("UNRELATED_TITLE", reason("{\"keywords\":\"Java, Java Full Stack, Backend Developer\"}", "Java Trainer"));
    }
}
