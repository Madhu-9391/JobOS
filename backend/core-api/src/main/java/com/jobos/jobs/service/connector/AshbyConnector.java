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
 * Ashby's public job board API: https://api.ashbyhq.com/posting-api/job-board/{boardName}
 * Documented, public, no API key — this is what powers Ashby's own embeddable job board widget.
 */
@Component
@RequiredArgsConstructor
public class AshbyConnector implements JobSourceConnector {

    private final JobBoardHttp http;

    @Value("${jobos.ingestion.ashby-base-url:https://api.ashbyhq.com/posting-api/job-board}")
    private String baseUrl;

    @Override
    public String sourceName() {
        return "ashby";
    }

    @Override
    public List<Job> fetchJobs(String boardName) {
        JsonNode response = http.get(baseUrl + "/{boardName}?includeCompensation=true", boardName);
        List<Job> jobs = new ArrayList<>();
        for (JsonNode row : JobBoardHttp.completeList(response.get("jobs"))) {
            if (row.path("isListed").asBoolean(true)) jobs.add(mapToJob(row, boardName));
        }
        return jobs;
    }

    private Job mapToJob(JsonNode node, String boardName) {
        Job.RemoteType workplace = switch (node.path("workplaceType").asText("").toLowerCase(java.util.Locale.ROOT)) {
            case "remote" -> Job.RemoteType.REMOTE;
            case "hybrid" -> Job.RemoteType.HYBRID;
            case "on-site", "onsite" -> Job.RemoteType.ONSITE;
            default -> node.path("isRemote").asBoolean(false) ? Job.RemoteType.REMOTE : null;
        };
        String location = node.path("location").asText(null);

        return Job.builder()
                .source(sourceName())
                .sourceJobId(node.path("id").asText(node.path("jobUrl").asText()))
                .title(node.path("title").asText(null))
                .company(boardName)
                .location(location)
                .remoteType(workplace)
                .description(node.path("descriptionPlain").asText(node.path("description").asText("")))
                .applyUrl(node.path("applyUrl").asText(node.path("jobUrl").asText()))
                .rawJson(node)
                .scrapedAt(Instant.now())
                .createdAt(Instant.now())
                .updatedAt(Instant.now())
                .build();
    }
}
