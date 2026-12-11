package com.jobos.discovery;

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
import com.jobos.discovery.service.ImportResult;
import com.jobos.jobs.service.JobMatchingService;
import org.junit.jupiter.api.Test;
import org.springframework.core.task.TaskExecutor;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DiscoveryScoringOutcomeTest {

    @Test
    void firstImportValidatesAndUsesTheSameDataset() throws Exception {
        Fixture fixture = new Fixture(true);
        fixture.source.setPreviewedAt(null);
        var rows = List.of(new ObjectMapper().readTree("""
                {"title":"Java Developer","company":"Example","description":"Develop Java applications",
                 "applyUrl":"https://example.com/jobs/123"}
                """));
        when(fixture.apify.fetchItems("unit-test-token", "dataset123", 0, 50)).thenReturn(rows);
        var response = fixture.service.requestRun(fixture.userId, fixture.sourceId, false, true);
        assertEquals("SUCCEEDED", response.status());
        assertEquals("COMPLETED", response.scoringStatus());
        assertNotNull(fixture.source.getPreviewedAt());
        verify(fixture.importer).importItems(fixture.source, rows);
        verify(fixture.apify).startRun("unit-test-token", fixture.source.getActorId(), fixture.source.getInputJson(), 50);
    }

    @Test
    void invalidFirstDatasetStopsBeforeImportOrScoring() throws Exception {
        Fixture fixture = new Fixture(true);
        fixture.source.setPreviewedAt(null);
        var response = fixture.service.requestRun(fixture.userId, fixture.sourceId, false, true);
        assertEquals("FAILED", response.status());
        assertEquals(null, fixture.source.getPreviewedAt());
        org.mockito.Mockito.verifyNoInteractions(fixture.importer);
        verify(fixture.matching, org.mockito.Mockito.never()).scoreNewJobsForUser(any());
    }

    @Test
    void importRemainsSuccessfulWhenOptionalScoringFails() throws Exception {
        Fixture fixture = new Fixture(true);
        when(fixture.matching.scoreNewJobsForUser(fixture.userId)).thenThrow(new IllegalStateException("provider timeout"));

        var response = fixture.service.requestRun(fixture.userId, fixture.sourceId, false);

        assertEquals("SUCCEEDED", response.status());
        assertEquals("FAILED", response.scoringStatus());
        assertEquals(0, response.scoredJobs());
        assertNotNull(response.scoringError());
        assertTrue(response.scoringError().contains("retry scoring"));
        verify(fixture.importer).importItems(eq(fixture.source), anyList());
    }

    @Test
    void importExplainsThatScoringWasSkippedUntilMasterResumeExists() throws Exception {
        Fixture fixture = new Fixture(false);

        var response = fixture.service.requestRun(fixture.userId, fixture.sourceId, false);

        assertEquals("SUCCEEDED", response.status());
        assertEquals("SKIPPED_NO_MASTER_RESUME", response.scoringStatus());
        assertEquals(0, response.scoredJobs());
        assertTrue(response.scoringError().contains("master resume"));
    }

    @Test
    void successfulScoringIsReportedSeparatelyFromImport() throws Exception {
        Fixture fixture = new Fixture(true);
        when(fixture.matching.scoreNewJobsForUser(fixture.userId)).thenReturn(4);

        var response = fixture.service.requestRun(fixture.userId, fixture.sourceId, false);

        assertEquals("SUCCEEDED", response.status());
        assertEquals("COMPLETED", response.scoringStatus());
        assertEquals(4, response.scoredJobs());
        assertEquals(null, response.scoringError());
    }

    @Test
    void resumesARecordedActorRunWithoutStartingAnother() throws Exception {
        Fixture fixture = new Fixture(true);
        fixture.run.setStatus(DiscoveryRun.Status.RUNNING);
        fixture.run.setStartedAt(java.time.Instant.now().minusSeconds(30));
        fixture.run.setApifyRunId("run12345");
        when(fixture.runs.findRunnableIds()).thenReturn(List.of(fixture.runId));
        when(fixture.apify.getRun("unit-test-token", "run12345"))
                .thenReturn(new ApifyRun("run12345", "SUCCEEDED", "dataset123", null, null));

        fixture.service.resumeDueWork();
        fixture.service.resumeDueWork();

        assertEquals(DiscoveryRun.Status.SUCCEEDED, fixture.run.getStatus());
        assertEquals(DiscoveryRun.ScoringStatus.COMPLETED, fixture.run.getScoringStatus());
        verify(fixture.apify, org.mockito.Mockito.never()).startRun(any(), any(), any(), org.mockito.ArgumentMatchers.anyInt());
        verify(fixture.importer).importItems(eq(fixture.source), anyList());
    }

    @Test
    void unfinishedActorStartCannotBeReplayed() throws Exception {
        Fixture fixture = new Fixture(true);
        fixture.run.setStatus(DiscoveryRun.Status.RUNNING);
        when(fixture.runs.findRunnableIds()).thenReturn(List.of(fixture.runId));

        fixture.service.resumeDueWork();

        assertEquals(DiscoveryRun.Status.FAILED, fixture.run.getStatus());
        assertTrue(fixture.run.getError().contains("did not confirm the actor start"));
        org.mockito.Mockito.verifyNoInteractions(fixture.apify, fixture.importer);
    }

    @Test
    void resumesPendingScoringWithoutFetchingOrImportingAgain() throws Exception {
        Fixture fixture = new Fixture(true);
        fixture.run.setStatus(DiscoveryRun.Status.SUCCEEDED);
        fixture.run.setScoringStatus(DiscoveryRun.ScoringStatus.PENDING);
        fixture.run.setJobsCreated(2);
        when(fixture.runs.findRunnableIds()).thenReturn(List.of(fixture.runId));

        fixture.service.resumeDueWork();
        fixture.service.resumeDueWork();

        assertEquals(2, fixture.run.getJobsCreated());
        assertEquals(DiscoveryRun.ScoringStatus.COMPLETED, fixture.run.getScoringStatus());
        verify(fixture.matching).scoreNewJobsForUser(fixture.userId);
        org.mockito.Mockito.verifyNoInteractions(fixture.apify, fixture.importer);
    }

    private static final class Fixture {
        private final UUID userId = UUID.randomUUID();
        private final UUID sourceId = UUID.randomUUID();
        private final UUID runId = UUID.randomUUID();
        private final DiscoverySource source = DiscoverySource.builder()
                .id(sourceId).userId(userId).label("Java jobs")
                .portal(DiscoverySource.Portal.OTHER).actorId("sample~job-actor")
                .maxItems(50).intervalMinutes(1440).previewedAt(java.time.Instant.now()).enabled(true).build();
        private final DiscoveryRun run = DiscoveryRun.builder()
                .id(runId).sourceId(sourceId).userId(userId)
                .status(DiscoveryRun.Status.REQUESTED).preview(false)
                .createdAt(java.time.Instant.now()).build();
        private final DiscoverySourceRepository sources = mock(DiscoverySourceRepository.class);
        private final DiscoveryRunRepository runs = mock(DiscoveryRunRepository.class);
        private final ApifyCredentialService credentials = mock(ApifyCredentialService.class);
        private final ApifyClient apify = mock(ApifyClient.class);
        private final DiscoveredJobImporter importer = mock(DiscoveredJobImporter.class);
        private final JobMatchingService matching = mock(JobMatchingService.class);
        private final DiscoveryExecutionService service;

        private Fixture(boolean hasMasterResume) throws Exception {
            ObjectMapper mapper = new ObjectMapper();
            when(sources.lockOwnedSource(sourceId, userId)).thenReturn(Optional.of(source));
            when(sources.findById(sourceId)).thenReturn(Optional.of(source));
            when(sources.save(any(DiscoverySource.class))).thenAnswer(invocation -> invocation.getArgument(0));
            when(credentials.isConnected(userId)).thenReturn(true);
            when(credentials.token(userId)).thenReturn("unit-test-token");
            when(runs.countBySourceIdAndUserIdAndStatusIn(eq(sourceId), eq(userId), anyList())).thenReturn(0L);
            when(runs.saveAndFlush(any(DiscoveryRun.class))).thenAnswer(invocation -> {
                DiscoveryRun requested = invocation.getArgument(0);
                run.setValidateBeforeImport(requested.isValidateBeforeImport());
                return run;
            });
            when(runs.tryLock(runId)).thenReturn(Optional.of(run));
            when(runs.lockForCheckpoint(runId)).thenReturn(Optional.of(run));
            when(runs.save(any(DiscoveryRun.class))).thenAnswer(invocation -> invocation.getArgument(0));
            when(apify.startRun("unit-test-token", source.getActorId(), source.getInputJson(), 50))
                    .thenReturn(new ApifyRun("run12345", "SUCCEEDED", "dataset123", 0.01, null));
            when(apify.fetchItems("unit-test-token", "dataset123", 0, 50))
                    .thenReturn(List.of(mapper.readTree("{\"id\":\"job-1\"}")));
            when(importer.importItems(eq(source), anyList()))
                    .thenReturn(new ImportResult(1, 0, 0, Map.of(), Map.of()));
            when(matching.hasActiveMasterResume(userId)).thenReturn(hasMasterResume);
            TaskExecutor directExecutor = Runnable::run;
            service = new DiscoveryExecutionService(sources, runs, credentials, apify,
                    new ApifyProperties(), importer, matching, directExecutor, mock(PlatformTransactionManager.class));
        }
    }
}
