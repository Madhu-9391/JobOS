package com.jobos.beastmode;

import com.jobos.beastmode.service.BeastModeOrchestrator;
import com.jobos.beastmode.service.BeastModeStartService;
import com.jobos.common.exception.AuthException;
import com.jobos.jobs.service.JobIngestionService;
import com.jobos.jobs.service.JobMatchingService;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class BeastModeStartServiceTest {
    private final UUID user = UUID.randomUUID();
    private final JobIngestionService ingestion = mock(JobIngestionService.class);
    private final JobMatchingService matching = mock(JobMatchingService.class);
    private final BeastModeOrchestrator queue = mock(BeastModeOrchestrator.class);
    private final com.jobos.discovery.repository.DiscoverySourceRepository sources = mock(com.jobos.discovery.repository.DiscoverySourceRepository.class);
    private final com.jobos.discovery.service.DiscoveryExecutionService discovery = mock(com.jobos.discovery.service.DiscoveryExecutionService.class);
    private final BeastModeStartService service = new BeastModeStartService(ingestion, matching, queue, sources, discovery);

    @Test
    void discoversAndScoresBeforeQueueing() {
        when(matching.hasActiveMasterResume(user)).thenReturn(true);
        service.start(user, null);
        var order = inOrder(ingestion, matching, queue);
        order.verify(ingestion).ingestAll();
        order.verify(matching).scoreNewJobsForUser(user);
        order.verify(queue).triggerRun(user, null, java.util.List.of(), java.util.List.of());
    }

    @Test
    void missingResumeDoesNotStartAnEmptyRun() {
        assertThrows(AuthException.class, () -> service.start(user, null));
        verifyNoInteractions(ingestion, queue);
    }
    @Test
    void aFailedSourceDoesNotBlockRemainingImports() {
        var failed = UUID.randomUUID();
        var healthy = UUID.randomUUID();
        var importId = UUID.randomUUID();
        when(matching.hasActiveMasterResume(user)).thenReturn(true);
        when(sources.findEnabledIds(user)).thenReturn(java.util.List.of(failed, healthy));
        when(discovery.requestDueImport(eq(user), eq(failed), any())).thenThrow(new IllegalStateException());
        when(discovery.requestDueImport(eq(user), eq(healthy), any())).thenReturn(java.util.Optional.of(importId));
        service.start(user, null);
        verify(queue).triggerRun(user, null, java.util.List.of(importId), java.util.List.of(failed));
    }
}
