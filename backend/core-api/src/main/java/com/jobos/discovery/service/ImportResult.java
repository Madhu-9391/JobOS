package com.jobos.discovery.service;

import java.util.Map;

/** What happened to a batch of scraped items. created + duplicates + skipped always equals the items offered. */
public record ImportResult(int created, int duplicates, int skipped, Map<String, Integer> skipReasons,
                           Map<String, Integer> duplicateReasons) {
}
