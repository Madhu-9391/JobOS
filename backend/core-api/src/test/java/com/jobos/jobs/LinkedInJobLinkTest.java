package com.jobos.jobs;

import com.jobos.jobs.service.LinkedInJobLink;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LinkedInJobLinkTest {
    @Test
    void normalizesLocalAndSluggedPostingLinksToTheSameJob() {
        var direct = LinkedInJobLink.parse("https://www.linkedin.com/jobs/view/123456/?trackingId=random").orElseThrow();
        var slugged = LinkedInJobLink.parse("https://in.linkedin.com/jobs/view/java-developer-123456?refId=other").orElseThrow();
        assertEquals(direct, slugged);
        assertEquals("https://www.linkedin.com/jobs/view/123456/", direct.url());
    }

    @Test
    void checksDomainBoundaryAndOnlyImportsDirectHttpsPostingLinks() {
        assertTrue(LinkedInJobLink.requiresManualHandoff("https://www.linkedin.com./jobs/view/123"));
        assertTrue(LinkedInJobLink.requiresManualHandoff("https://lnkd.in/some-posting"));
        assertFalse(LinkedInJobLink.requiresManualHandoff("https://jobs.linkedin.com.example.com/jobs/view/123"));
        assertTrue(LinkedInJobLink.parse("https://jobs.linkedin.com.example.com/jobs/view/123").isEmpty());
        assertTrue(LinkedInJobLink.parse("https://user@linkedin.com/jobs/view/123").isEmpty());
        assertTrue(LinkedInJobLink.parse("https://linkedin.com/jobs/search/?currentJobId=123").isEmpty());
        assertTrue(LinkedInJobLink.parse("http://linkedin.com/jobs/view/123").isEmpty());
    }
}
