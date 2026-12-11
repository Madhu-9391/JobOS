package com.jobos.jobs.service.connector;

import com.fasterxml.jackson.databind.JsonNode;
import com.jobos.jobs.entity.Job;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Value;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Lever's public postings API: https://api.lever.co/v0/postings/{company}?mode=json
 * Documented and public — this is the same endpoint Lever's own "embed our jobs on your
 * site" widget uses.
 */
@Component
@RequiredArgsConstructor
public class LeverConnector implements JobSourceConnector {

    private final JobBoardHttp http;

    @Value("${jobos.ingestion.lever-base-url:https://api.lever.co/v0/postings}")
    private String baseUrl;

    @Override
    public String sourceName() {
        return "lever";
    }

    @Override
    public List<Job> fetchJobs(String company) {
        boolean eu = company.startsWith("eu:");
        String board = eu ? company.substring(3) : company;
        String endpoint = eu ? "https://api.eu.lever.co/v0/postings" : baseUrl;
        List<Job> jobs = new ArrayList<>();
        int pageSize = 100;
        for (int offset = 0; offset < 2000; offset += pageSize) {
            JsonNode page = JobBoardHttp.completeList(http.get(endpoint + "/{company}?mode=json&skip={skip}&limit={limit}",
                    board, offset, pageSize));
            if (page.size() > pageSize) throw new IllegalStateException("Lever returned an invalid page size");
            page.forEach(row -> jobs.add(mapToJob(row, board)));
            if (page.size() < pageSize) return jobs;
        }
        throw new IllegalStateException("Lever board exceeded the complete snapshot limit");
    }

    private Job mapToJob(JsonNode node, String company) {
        String location = node.path("categories").path("location").asText(null);
        String workplace = node.path("workplaceType").asText("");
        String descriptionHtml = node.path("descriptionPlain").asText(
                node.path("description").asText(""));

        return Job.builder()
                .source(sourceName())
                .sourceJobId(node.path("id").asText())
                .title(node.path("text").asText(null))
                .company(company)
                .location(location)
                .remoteType(inferRemoteType(workplace))
                .description(descriptionHtml)
                .applyUrl(node.path("applyUrl").asText(node.path("hostedUrl").asText()))
                .rawJson(node)
                .scrapedAt(Instant.now())
                .createdAt(Instant.now())
                .updatedAt(Instant.now())
                .build();
    }

    private Job.RemoteType inferRemoteType(String workplace) {
        return switch (workplace.toLowerCase(java.util.Locale.ROOT)) {
            case "remote" -> Job.RemoteType.REMOTE;
            case "hybrid" -> Job.RemoteType.HYBRID;
            case "on-site", "onsite" -> Job.RemoteType.ONSITE;
            default -> null;
        };
    }
}
