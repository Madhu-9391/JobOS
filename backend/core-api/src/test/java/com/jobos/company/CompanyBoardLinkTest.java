package com.jobos.company;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CompanyBoardLinkTest {
    @Test
    void recognizesHostedProviderBoardsAndPreservesCaseSensitiveIdentifiers() {
        assertEquals(new CompanyBoardLink("greenhouse", "Acme"), parse("https://job-boards.greenhouse.io/Acme/"));
        assertEquals(new CompanyBoardLink("lever", "eu:acme"), parse("https://jobs.eu.lever.co/acme"));
        assertEquals(new CompanyBoardLink("ashby", "Acme"), parse("https://jobs.ashbyhq.com/Acme"));
    }

    @Test
    void doesNotResolveArbitraryUrlsOrTreatIndividualPostingsAsBoardLinks() {
        assertTrue(CompanyBoardLink.detect("https://careers.example.com/acme").isEmpty());
        assertTrue(CompanyBoardLink.detect("https://jobs.lever.co.evil.example/acme").isEmpty());
        assertTrue(CompanyBoardLink.detect("https://jobs.lever.co/acme/posting").isEmpty());
        assertThrows(IllegalArgumentException.class, () -> CompanyBoardLink.canonicalHttps("http://localhost/a"));
    }

    private CompanyBoardLink parse(String url) {
        return CompanyBoardLink.detect(CompanyBoardLink.canonicalHttps(url)).orElseThrow();
    }
}
