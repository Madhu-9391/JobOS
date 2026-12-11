package com.jobos.jobs;

import com.jobos.jobs.service.JobFingerprint;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class JobFingerprintTest {

    @Test
    void theSamePostingFromTwoPortalsGetsTheSameFingerprint() {
        String fromNaukri = JobFingerprint.of("Acme Technologies Pvt Ltd", "Senior Engineer (Backend)", "Bengaluru, Karnataka, India");
        String fromWellfound = JobFingerprint.of("ACME Technologies", "senior engineer", "Bangalore");

        assertEquals(fromNaukri, fromWellfound);
    }

    @Test
    void punctuationCaseAndLegalSuffixesDoNotMatter() {
        assertEquals(JobFingerprint.of("Acme, Inc.", "Data Scientist", "Pune"), JobFingerprint.of("acme", "DATA  SCIENTIST!", "pune"));
    }

    @Test
    void differentLocationsOrTitlesAreDifferentJobs() {
        String base = JobFingerprint.of("Acme", "Software Engineer", "Pune");

        assertNotEquals(base, JobFingerprint.of("Acme", "Software Engineer", "Mumbai"));   // never hide a real opportunity as a duplicate
        assertNotEquals(base, JobFingerprint.of("Acme", "Staff Engineer", "Pune"));
        assertNotEquals(base, JobFingerprint.of("Other Co", "Software Engineer", "Pune"));
    }

    @Test
    void knownCitySpellingsAreUnified() {
        assertEquals(JobFingerprint.of("A", "T", "Gurugram"), JobFingerprint.of("A", "T", "Gurgaon, Haryana"));
        assertEquals(JobFingerprint.of("A", "T", "Bombay"), JobFingerprint.of("A", "T", "Mumbai"));
    }

    @Test
    void missingPartsAreTolerated() {
        assertNotNull(JobFingerprint.of(null, null, null));
        assertEquals(JobFingerprint.of("Acme", "Engineer", null), JobFingerprint.of("Acme", "Engineer", "  "));
    }

    @Test
    void itIsA32CharacterHexStringAndStable() {
        String fingerprint = JobFingerprint.of("Acme", "Engineer", "Pune");

        assertEquals(32, fingerprint.length());
        assertTrue(fingerprint.matches("[0-9a-f]{32}"));
        assertEquals(fingerprint, JobFingerprint.of("Acme", "Engineer", "Pune"));
    }
}
