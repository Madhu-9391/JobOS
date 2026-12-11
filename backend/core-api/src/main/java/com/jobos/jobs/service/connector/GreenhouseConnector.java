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
 * Greenhouse's public job board API: https://boards-api.greenhouse.io/v1/boards/{token}/jobs
 * No API key needed — this is Greenhouse's own documented, public, ToS-permitted endpoint
 * for embedding a company's job listings elsewhere.
 */
@Component
@RequiredArgsConstructor
public class GreenhouseConnector implements JobSourceConnector {

    private final JobBoardHttp http;

    @Value("${jobos.ingestion.greenhouse-base-url:https://boards-api.greenhouse.io/v1/boards}")
    private String baseUrl;

    @Override
    public String sourceName() {
        return "greenhouse";
    }

    @Override
    public List<Job> fetchJobs(String boardToken) {
        JsonNode response = http.get(baseUrl + "/{token}/jobs?content=true", boardToken);
        JsonNode rows = JobBoardHttp.completeList(response.get("jobs"));
        if (response.path("meta").has("total") && response.path("meta").path("total").asInt(-1) != rows.size()) {
            throw new IllegalStateException("Greenhouse returned an incomplete snapshot");
        }
        List<Job> jobs = new ArrayList<>();
        rows.forEach(row -> jobs.add(mapToJob(row, boardToken)));
        return jobs;
    }

    private Job mapToJob(JsonNode node, String boardToken) {
        String location = node.path("location").path("name").asText(null);

        return Job.builder()
                .source(sourceName())
                .sourceJobId(node.path("id").asText())
                .title(node.path("title").asText(null))
                .company(boardToken) // Greenhouse board tokens are typically the company name/slug
                .location(location)
                .remoteType(inferRemoteType(location, node.path("content").asText("")))
                .description(node.path("content").asText(""))
                .applyUrl(node.path("absolute_url").asText())
                .rawJson(node)
                .scrapedAt(Instant.now())
                .createdAt(Instant.now())
                .updatedAt(Instant.now())
                .build();
    }

    private Job.RemoteType inferRemoteType(String location, String description) {
        String haystack = ((location != null ? location : "") + " " + description).toLowerCase();
        if (haystack.contains("hybrid")) return Job.RemoteType.HYBRID;
        if (haystack.contains("remote")) return Job.RemoteType.REMOTE;
        if (haystack.contains("on-site") || haystack.contains("onsite")) return Job.RemoteType.ONSITE;
        return null;
    }
}
