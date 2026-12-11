package com.jobos.discovery.normalize;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class UrlCanonicalizerTest {

    private static Optional<String> canon(String url) {
        return UrlCanonicalizer.canonical(url);
    }

    @Test
    void trackingNoiseFragmentsDefaultPortsAndTrailingSlashesAreRemoved() {
        assertEquals("https://www.linkedin.com/jobs/view/123?currentJobId=123",
                canon("HTTPS://WWW.LinkedIn.com:443/jobs/view/123/?trackingId=abc&refId=x&utm_source=y&currentJobId=123#frag").orElseThrow());
        assertEquals("http://example.com/x", canon("http://example.com:80/x/").orElseThrow());
    }

    @Test
    void meaningfulQueryParametersAndNonDefaultPortsSurvive() {
        assertEquals("https://jobs.example.com:8443/apply?jobId=7&lang=en",
                canon("https://jobs.example.com:8443/apply?jobId=7&utm_campaign=z&lang=en").orElseThrow());
    }

    @Test
    void aBareDomainGetsARootPath() {
        assertEquals("https://example.com/", canon("https://example.com").orElseThrow());
    }

    @Test
    void theSamePostingWithDifferentTrackingCanonicalisesToTheSameUrl() {
        assertEquals(canon("https://www.linkedin.com/jobs/view/1/?trackingId=a").orElseThrow(),
                canon("https://www.linkedin.com/jobs/view/1?refId=b&utm_medium=c").orElseThrow());
    }

    @Test
    void onlyHttpAndHttpsAreAccepted() {
        for (String url : new String[]{"javascript:alert(1)", "ftp://example.com/x", "data:text/html,hi", "file:///etc/passwd",
                "mailto:a@example.com", "//example.com/x", "example.com/x", ""}) {
            assertTrue(canon(url).isEmpty(), url);
        }
        assertTrue(canon(null).isEmpty());
    }

    @Test
    void urlsThatCouldAimALaterBrowserSessionAtInternalServicesAreRefused() {
        for (String url : new String[]{
                "http://127.0.0.1/x", "http://169.254.169.254/latest/meta-data", "http://10.0.0.5/", "http://192.168.1.1/admin", "http://[::1]/",
                "http://2130706433/", "http://0x7f.0.0.1/", "http://0177.0.0.1/",
                "http://postgres:5432/", "http://core-api:8080/actuator/health", "http://rabbitmq:15672/", "http://localhost:8080/",
                "https://intranet.corp/x", "http://printer.local/", "https://api.internal/x", "http://thing.localhost/"}) {
            assertTrue(canon(url).isEmpty(), "should be refused: " + url);
        }
    }

    @Test
    void credentialsEmbeddedInAUrlAreRefused() {
        assertTrue(canon("https://user:secret@example.com/x").isEmpty());
        assertTrue(canon("https://token@example.com/x").isEmpty());
    }

    @Test
    void whitespaceControlCharactersAndOverlongUrlsAreRefused() {
        assertTrue(canon("https://example.com/a b").isEmpty());
        assertTrue(canon("https://example.com/a\nb").isEmpty());
        assertTrue(canon("https://example.com/" + "a".repeat(1100)).isEmpty());
    }

    @Test
    void ordinaryJobPortalUrlsPass() {
        for (String url : new String[]{"https://www.naukri.com/job-listings-java-developer-foo-pune-230101900123",
                "https://wellfound.com/jobs/12345-founding-engineer", "https://boards.greenhouse.io/acme/jobs/4012345",
                "https://jobs.lever.co/acme/8f1c2e3a", "https://www.instahyre.com/job-12345-backend-engineer-at-acme/"}) {
            assertTrue(canon(url).isPresent(), url);
        }
    }
}
