package com.jobos.jobs.service;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

import java.util.List;
import java.util.Map;

/**
 * Which company boards to pull from each connector. Backed by `jobos.ingestion.*` in
 * application.yml so adding a new company to track is a config change, not a code change.
 * Starts empty on purpose — YOU choose which companies matter to your search rather than
 * the platform silently scraping an opinionated hardcoded list.
 */
@Configuration
@ConfigurationProperties(prefix = "jobos.ingestion")
@Getter
@Setter
public class IngestionProperties {

    /** Map of connector name -> list of board tokens/company slugs to pull from that source. */
    private Map<String, List<String>> boards = Map.of(
            "greenhouse", List.of(),
            "lever", List.of(),
            "ashby", List.of()
    );
}
