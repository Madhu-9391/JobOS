package com.jobos.jobs;

import com.jobos.jobs.dto.JobCatalogItem;
import com.jobos.jobs.entity.Job;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class JobCatalogItemTest {

    @Test
    void keepsAnUnscoredJobVisibleAndSaveableWithoutMatchData() {
        Job job = Job.builder()
                .id(UUID.randomUUID())
                .title("Software Engineer")
                .company("Example Co")
                .scrapedAt(Instant.now())
                .build();

        JobCatalogItem item = JobCatalogItem.from(job, null, true);

        assertEquals(job.getId(), item.jobId());
        assertNull(item.matchId());
        assertFalse(item.scored());
        assertNull(item.atsScore());
        assertEquals("BOOKMARKED", item.status());
        assertTrue(item.saved());
        assertTrue(item.matchedSkills().isEmpty());
        assertTrue(item.missingSkills().isEmpty());
    }
}
