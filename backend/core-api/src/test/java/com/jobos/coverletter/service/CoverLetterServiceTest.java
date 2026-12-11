package com.jobos.coverletter.service;

import com.jobos.application.entity.Application;
import com.jobos.application.repository.ApplicationRepository;
import com.jobos.common.exception.AuthException;
import com.jobos.coverletter.repository.CoverLetterRepository;
import com.jobos.jobs.entity.Job;
import com.jobos.jobs.repository.JobRepository;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class CoverLetterServiceTest {

    @Test
    void generationRejectsApplicationOwnedByAnotherUser() {
        CoverLetterRepository letters = mock(CoverLetterRepository.class);
        JobRepository jobs = mock(JobRepository.class);
        ApplicationRepository applications = mock(ApplicationRepository.class);
        CoverLetterService service = new CoverLetterService(letters, jobs, applications, mock(RabbitTemplate.class), mock(com.jobos.coverletter.messaging.CoverLetterAgentListener.class));
        UUID userId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        UUID applicationId = UUID.randomUUID();
        when(jobs.findVisibleById(jobId, userId)).thenReturn(Optional.of(Job.builder().id(jobId).build()));
        when(applications.findByIdAndUserId(applicationId, userId)).thenReturn(Optional.empty());

        assertThrows(AuthException.class, () -> service.requestGeneration(userId, jobId, applicationId));
        verify(letters, never()).save(any());
    }

    @Test
    void generationRejectsApplicationForDifferentJob() {
        CoverLetterRepository letters = mock(CoverLetterRepository.class);
        JobRepository jobs = mock(JobRepository.class);
        ApplicationRepository applications = mock(ApplicationRepository.class);
        CoverLetterService service = new CoverLetterService(letters, jobs, applications, mock(RabbitTemplate.class), mock(com.jobos.coverletter.messaging.CoverLetterAgentListener.class));
        UUID userId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        UUID applicationId = UUID.randomUUID();
        when(jobs.findVisibleById(jobId, userId)).thenReturn(Optional.of(Job.builder().id(jobId).build()));
        when(applications.findByIdAndUserId(applicationId, userId)).thenReturn(Optional.of(
                Application.builder().id(applicationId).userId(userId).jobId(UUID.randomUUID()).build()));

        assertThrows(AuthException.class, () -> service.requestGeneration(userId, jobId, applicationId));
        verify(letters, never()).save(any());
    }
    @Test
    void incompletePdfCannotPassPreparationBarrier() {
        var letters = mock(CoverLetterRepository.class);
        var generator = mock(com.jobos.coverletter.messaging.CoverLetterAgentListener.class);
        var service = new CoverLetterService(letters, mock(JobRepository.class), mock(ApplicationRepository.class), mock(RabbitTemplate.class), generator);
        UUID user = UUID.randomUUID(), job = UUID.randomUUID(), id = UUID.randomUUID();
        var letter = com.jobos.coverletter.entity.CoverLetter.builder().id(id).userId(user).jobId(job)
                .status(com.jobos.coverletter.entity.CoverLetter.Status.COMPLETE).content("Letter body").build();
        when(letters.findByIdAndUserId(id, user)).thenReturn(Optional.of(letter));
        assertThrows(IllegalStateException.class, () -> service.requireReady(user, job, id));
        letter.setPdfObjectKey("test.pdf");
        service.requireReady(user, job, id);
    }
}
