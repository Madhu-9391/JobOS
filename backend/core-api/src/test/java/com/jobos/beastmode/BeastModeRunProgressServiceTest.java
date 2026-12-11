package com.jobos.beastmode;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.jobos.beastmode.entity.BeastModeRun;
import com.jobos.beastmode.repository.BeastModeRunRepository;
import com.jobos.beastmode.service.BeastModeRunProgressService;
import com.jobos.jobs.repository.JobMatchRepository;
import com.jobos.notification.service.NotificationService;
import org.junit.jupiter.api.Test;
import java.util.Optional;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class BeastModeRunProgressServiceTest {
    @Test void partialCompletionIsNotReportedAsSuccess() {
        var runs = mock(BeastModeRunRepository.class);
        var matches = mock(JobMatchRepository.class);
        var notifications = mock(NotificationService.class);
        var id = UUID.randomUUID();
        var user = UUID.randomUUID();
        var run = BeastModeRun.builder().id(id).userId(user).applicationsCreated(1)
                .errors(JsonNodeFactory.instance.arrayNode().add("outreach failed")).build();
        when(runs.findByIdForUpdate(id)).thenReturn(Optional.of(run));
        new BeastModeRunProgressService(runs, matches, notifications).completeIfFinished(id);
        assertEquals(BeastModeRun.Status.PARTIALLY_COMPLETED, run.getStatus());
        verify(notifications).create(eq(user), eq("BEAST_MODE_PARTIAL"), anyString(), anyString(), eq("/beast-mode"));
    }
}
