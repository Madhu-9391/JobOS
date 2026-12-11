package com.jobos.resume.service;

import com.jobos.common.exception.AuthException;
import com.jobos.common.storage.ObjectStorageService;
import com.jobos.resume.entity.Resume;
import com.jobos.resume.repository.ResumeRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ResumeArtifactDownloadServiceTest {

    private ResumeRepository resumeRepository;
    private ObjectStorageService objectStorageService;
    private ResumeArtifactDownloadService service;

    @BeforeEach
    void setUp() {
        resumeRepository = mock(ResumeRepository.class);
        objectStorageService = mock(ObjectStorageService.class);
        service = new ResumeArtifactDownloadService(resumeRepository, objectStorageService);
        ReflectionTestUtils.setField(service, "resumeBucket", "jobos-resumes");
    }

    @Test
    void returnsFreshPdfLinkForOwnedTailoredResume() {
        UUID userId = UUID.randomUUID();
        UUID resumeId = UUID.randomUUID();
        Resume resume = Resume.builder().id(resumeId).userId(userId).type(Resume.Type.TAILORED)
                .version(2).rawText("Tailored resume content").pdfObjectKey("resumes/user/resume.pdf")
                .createdAt(Instant.now()).isActive(false).build();
        when(resumeRepository.findByIdAndUserId(resumeId, userId)).thenReturn(Optional.of(resume));
        when(objectStorageService.presignedDownloadUrl("jobos-resumes", "resumes/user/resume.pdf"))
                .thenReturn("https://storage.example/download?signature=fresh");

        var response = service.getDownload(userId, resumeId, " PDF ");

        assertEquals("pdf", response.format());
        assertEquals("https://storage.example/download?signature=fresh", response.downloadUrl());
    }

    @Test
    void doesNotAllowDownloadingAnotherUsersResume() {
        UUID userId = UUID.randomUUID();
        UUID resumeId = UUID.randomUUID();
        when(resumeRepository.findByIdAndUserId(resumeId, userId)).thenReturn(Optional.empty());

        assertThrows(AuthException.class, () -> service.getDownload(userId, resumeId, "pdf"));
        verifyNoInteractions(objectStorageService);
    }

    @Test
    void rejectsUnsupportedFormatBeforeReadingResume() {
        assertThrows(AuthException.class, () -> service.getDownload(UUID.randomUUID(), UUID.randomUUID(), "tex"));
        verifyNoInteractions(resumeRepository, objectStorageService);
    }

    @Test
    void reportsWhenArtifactWasNotGenerated() {
        UUID userId = UUID.randomUUID();
        UUID resumeId = UUID.randomUUID();
        Resume resume = Resume.builder().id(resumeId).userId(userId).type(Resume.Type.TAILORED)
                .version(1).rawText("Tailored resume content").createdAt(Instant.now()).build();
        when(resumeRepository.findByIdAndUserId(resumeId, userId)).thenReturn(Optional.of(resume));

        assertThrows(AuthException.class, () -> service.getDownload(userId, resumeId, "docx"));
        verifyNoInteractions(objectStorageService);
    }

    @Test
    void reportsWhenStorageCannotCreateDownloadLink() {
        UUID userId = UUID.randomUUID();
        UUID resumeId = UUID.randomUUID();
        Resume resume = Resume.builder().id(resumeId).userId(userId).type(Resume.Type.TAILORED)
                .version(1).rawText("Tailored resume content").docxObjectKey("resumes/user/resume.docx")
                .createdAt(Instant.now()).build();
        when(resumeRepository.findByIdAndUserId(resumeId, userId)).thenReturn(Optional.of(resume));
        when(objectStorageService.presignedDownloadUrl("jobos-resumes", "resumes/user/resume.docx")).thenReturn(null);

        assertThrows(AuthException.class, () -> service.getDownload(userId, resumeId, "docx"));
    }
}
