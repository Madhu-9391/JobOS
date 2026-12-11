package com.jobos.jobs.service.connector;

import com.jobos.jobs.entity.Job;

import java.util.List;

/**
 * Every connector here pulls from a source's *public* job-board API — no scraping of
 * platforms whose ToS prohibits it (LinkedIn, Indeed, Glassdoor). See the SAD's Module 1
 * notes for why. Each connector fetches raw postings for one company/board slug and maps
 * them into unsaved Job entities; JobIngestionService handles dedup + persistence.
 */
public interface JobSourceConnector {

    String sourceName();

    /** @param boardIdentifier the company's slug/token on this platform (e.g. Greenhouse's board token) */
    List<Job> fetchJobs(String boardIdentifier);
}
