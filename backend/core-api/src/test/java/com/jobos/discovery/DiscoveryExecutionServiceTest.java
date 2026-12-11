package com.jobos.discovery;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobos.discovery.apify.ApifyClient;
import com.jobos.discovery.apify.ApifyRun;
import com.jobos.discovery.entity.DiscoveryRun;
import com.jobos.discovery.entity.DiscoverySource;
import com.jobos.discovery.properties.ApifyProperties;
import com.jobos.discovery.repository.DiscoveryRunRepository;
import com.jobos.discovery.repository.DiscoverySourceRepository;
import com.jobos.discovery.service.ApifyCredentialService;
import com.jobos.discovery.service.DiscoveredJobImporter;
import com.jobos.discovery.service.DiscoveryExecutionService;
import com.jobos.discovery.dto.DiscoveryRunResponse;
import com.jobos.jobs.service.JobMatchingService;
import org.junit.jupiter.api.Test;
import org.springframework.core.task.TaskExecutor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.time.Instant;
import java.util.ArrayList;
import com.jobos.common.exception.AuthException;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DiscoveryExecutionServiceTest {

    @Test
    void aUserCanImportOnceAfterPreviewWithoutEnablingTheSchedule() {
        UUID userId = UUID.randomUUID();
        UUID sourceId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        DiscoverySource source = DiscoverySource.builder()
                .id(sourceId).userId(userId).label("Java jobs").portal(DiscoverySource.Portal.OTHER)
                .actorId("alice~jobs").maxItems(25).intervalMinutes(1440)
                .enabled(false).previewedAt(Instant.now()).build();
        DiscoverySourceRepository sources = mock(DiscoverySourceRepository.class);
        DiscoveryRunRepository runs = mock(DiscoveryRunRepository.class);
        ApifyCredentialService credentials = mock(ApifyCredentialService.class);
        ApifyClient apify = mock(ApifyClient.class);
        DiscoveredJobImporter importer = mock(DiscoveredJobImporter.class);
        JobMatchingService matching = mock(JobMatchingService.class);
        List<Runnable> queued = new ArrayList<>();
        TaskExecutor queuedExecutor = task -> queued.add(task);
        when(sources.lockOwnedSource(sourceId, userId)).thenReturn(Optional.of(source));
        when(credentials.isConnected(userId)).thenReturn(true);
        when(runs.countBySourceIdAndUserIdAndStatusIn(eq(sourceId), eq(userId), anyList())).thenReturn(0L);
        when(runs.saveAndFlush(any(DiscoveryRun.class))).thenAnswer(invocation -> {
            DiscoveryRun run = invocation.getArgument(0);
            run.setId(runId);
            return run;
        });

        DiscoveryExecutionService service = new DiscoveryExecutionService(sources, runs, credentials, apify,
                new ApifyProperties(), importer, matching, queuedExecutor, mock(PlatformTransactionManager.class));

        DiscoveryRunResponse response = service.requestRun(userId, sourceId, false);

        assertFalse(response.preview());
        assertEquals(1, queued.size(), "a one-off import must be queued even when the schedule is disabled");
        verify(sources).save(source);
    }

    @Test
    void manualImportRequiresSuccessfulPreview() {
        UUID userId = UUID.randomUUID();
        UUID sourceId = UUID.randomUUID();
        DiscoverySource source = DiscoverySource.builder()
                .id(sourceId).userId(userId).label("Java jobs").portal(DiscoverySource.Portal.OTHER)
                .actorId("alice~jobs").maxItems(25).intervalMinutes(1440).enabled(false).build();
        DiscoverySourceRepository sources = mock(DiscoverySourceRepository.class);
        DiscoveryRunRepository runs = mock(DiscoveryRunRepository.class);
        ApifyCredentialService credentials = mock(ApifyCredentialService.class);
        DiscoveryExecutionService service = new DiscoveryExecutionService(sources, runs, credentials,
                mock(ApifyClient.class), new ApifyProperties(), mock(DiscoveredJobImporter.class),
                mock(JobMatchingService.class), task -> { }, mock(PlatformTransactionManager.class));
        when(sources.lockOwnedSource(sourceId, userId)).thenReturn(Optional.of(source));
        when(credentials.isConnected(userId)).thenReturn(true);

        AuthException error = assertThrows(AuthException.class, () -> service.requestRun(userId, sourceId, false));

        assertEquals("SOURCE_PREVIEW_REQUIRED", error.getErrorCode());
    }

    @Test
    void previewReturnsDatasetDiagnosticsAndActorSpecificMappingSuggestions() throws Exception {
        UUID userId = UUID.randomUUID();
        UUID sourceId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        String datasetId = "dataset123";
        String token = "private-token";
        ObjectMapper mapper = new ObjectMapper();
        JsonNode actorItem = mapper.readTree("""
                {"id":"job-1","title":"Senior Java Developer",
                 "url":"https://www.naukri.com/job-listings-123",
                 "company":{"name":"Acme Systems"},
                 "description":{"full":"Build reliable Java services.","short":"Java services"},
                 "createdDate":1793786400000,"locations":[{"label":"Bengaluru"}]}""");

        DiscoverySource source = DiscoverySource.builder()
                .id(sourceId).userId(userId).label("Naukri jobs").portal(DiscoverySource.Portal.OTHER)
                .actorId("valig~naukri-jobs-scraper").maxItems(50).intervalMinutes(1440).build();
        DiscoveryRun run = DiscoveryRun.builder().id(runId).sourceId(sourceId).userId(userId)
                .status(DiscoveryRun.Status.REQUESTED).preview(true).createdAt(java.time.Instant.now()).build();

        DiscoverySourceRepository sources = mock(DiscoverySourceRepository.class);
        DiscoveryRunRepository runs = mock(DiscoveryRunRepository.class);
        ApifyCredentialService credentials = mock(ApifyCredentialService.class);
        ApifyClient apify = mock(ApifyClient.class);
        DiscoveredJobImporter importer = mock(DiscoveredJobImporter.class);
        JobMatchingService matching = mock(JobMatchingService.class);
        ApifyProperties properties = new ApifyProperties();
        TaskExecutor directExecutor = Runnable::run;

        when(sources.lockOwnedSource(sourceId, userId)).thenReturn(Optional.of(source));
        when(sources.findById(sourceId)).thenReturn(Optional.of(source));
        when(credentials.isConnected(userId)).thenReturn(true);
        when(credentials.token(userId)).thenReturn(token);
        when(runs.countBySourceIdAndUserIdAndStatusIn(eq(sourceId), eq(userId), anyList())).thenReturn(0L);
        when(runs.saveAndFlush(any(DiscoveryRun.class))).thenAnswer(invocation -> {
            DiscoveryRun savedRun = invocation.getArgument(0);
            savedRun.setId(runId);
            return savedRun;
        });
        when(runs.tryLock(runId)).thenReturn(Optional.of(run));
        when(runs.lockForCheckpoint(runId)).thenReturn(Optional.of(run));
        when(apify.startRun(token, source.getActorId(), source.getInputJson(), 20))
                .thenReturn(new ApifyRun("run12345", "SUCCEEDED", datasetId, 0.01, null));
        when(apify.fetchItems(token, datasetId, 0, 20)).thenReturn(List.of(actorItem));

        DiscoveryExecutionService service = new DiscoveryExecutionService(sources, runs, credentials, apify,
                properties, importer, matching, directExecutor, mock(PlatformTransactionManager.class));
        service.requestRun(userId, sourceId, true);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.getSynchronizations()
                    .forEach(synchronization -> synchronization.afterCommit());
        }
        DiscoveryRunResponse response = DiscoveryRunResponse.from(run);

        assertEquals(1, response.itemsFetched(), "status=" + response.status() + ", error=" + response.error());
        assertEquals(1, response.itemsValid(), "status=" + response.status() + ", error=" + response.error()
                + ", previewItems=" + response.previewItems());
        assertEquals(0, response.itemsSkipped());
        assertNull(response.skipReasons().get("MISSING_DESCRIPTION"));
        assertEquals("description.full", response.fieldMappingSuggestions().path("description").path("path").asText());
        assertEquals("Acme Systems", response.previewItems().get(0).path("mapped").path("company").asText());
        assertEquals("Build reliable Java services.",
                response.previewItems().get(0).path("mapped").path("description").asText());
        assertEquals("Build reliable Java services.",
                response.previewItems().get(0).path("raw").path("description").path("full").asText());
        verify(apify).fetchItems(token, datasetId, 0, 20);
    }
}
