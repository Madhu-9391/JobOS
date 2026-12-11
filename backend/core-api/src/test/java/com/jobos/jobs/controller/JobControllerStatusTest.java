package com.jobos.jobs.controller;

import com.jobos.jobs.entity.JobMatch;
import com.jobos.jobs.repository.JobMatchRepository;
import com.jobos.jobs.repository.JobRepository;
import com.jobos.jobs.repository.SavedJobRepository;
import com.jobos.jobs.service.IngestThrottle;
import com.jobos.jobs.service.JobIngestionService;
import com.jobos.jobs.service.JobMatchingService;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.Authentication;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class JobControllerStatusTest {

    @Test
    void userCannotSetInternalProcessingStatus() {
        JobMatchRepository matches = mock(JobMatchRepository.class);
        JobController controller = new JobController(mock(JobRepository.class), matches,
                mock(SavedJobRepository.class), mock(JobMatchingService.class),
                mock(JobIngestionService.class), mock(IngestThrottle.class));
        Authentication auth = mock(Authentication.class);
        UUID userId = UUID.randomUUID();
        UUID matchId = UUID.randomUUID();
        when(auth.getPrincipal()).thenReturn(userId);

        assertThrows(IllegalArgumentException.class,
                () -> controller.updateStatus(auth, matchId, JobMatch.Status.PROCESSING));
        verify(matches, never()).save(any());
    }

    @Test
    void userCanStillHideTheirOwnJobMatch() {
        JobMatchRepository matches = mock(JobMatchRepository.class);
        JobController controller = new JobController(mock(JobRepository.class), matches,
                mock(SavedJobRepository.class), mock(JobMatchingService.class),
                mock(JobIngestionService.class), mock(IngestThrottle.class));
        Authentication auth = mock(Authentication.class);
        UUID userId = UUID.randomUUID();
        UUID matchId = UUID.randomUUID();
        JobMatch match = JobMatch.builder().id(matchId).userId(userId).status(JobMatch.Status.NEW).build();
        when(auth.getPrincipal()).thenReturn(userId);
        when(matches.findById(matchId)).thenReturn(Optional.of(match));

        controller.updateStatus(auth, matchId, JobMatch.Status.HIDDEN);

        org.junit.jupiter.api.Assertions.assertEquals(JobMatch.Status.HIDDEN, match.getStatus());
        verify(matches).save(match);
    }
    @Test
    void userCannotResetAnAlreadyAppliedMatchBackToNew() {
        JobMatchRepository matches = mock(JobMatchRepository.class);
        JobController controller = new JobController(mock(JobRepository.class), matches,
                mock(SavedJobRepository.class), mock(JobMatchingService.class),
                mock(JobIngestionService.class), mock(IngestThrottle.class));
        Authentication auth = mock(Authentication.class);
        UUID userId = UUID.randomUUID();
        UUID matchId = UUID.randomUUID();
        JobMatch match = JobMatch.builder().id(matchId).userId(userId).status(JobMatch.Status.APPLIED).build();
        when(auth.getPrincipal()).thenReturn(userId);
        when(matches.findById(matchId)).thenReturn(Optional.of(match));

        assertThrows(IllegalArgumentException.class,
                () -> controller.updateStatus(auth, matchId, JobMatch.Status.NEW));
        verify(matches, never()).save(any());
    }

}
