package com.jobos.resume;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobos.common.ai.AiHub;
import com.jobos.common.exception.AuthException;
import com.jobos.common.metrics.MetricsService;
import com.jobos.common.storage.ObjectStorageService;
import com.jobos.jobs.repository.JobRepository;
import com.jobos.jobs.service.AtsScoringService;
import com.jobos.notification.service.NotificationService;
import com.jobos.resume.entity.Resume;
import com.jobos.resume.repository.ResumeEmbeddingDao;
import com.jobos.resume.repository.ResumeRepository;
import com.jobos.resume.service.LatexResumeTemplateService;
import com.jobos.resume.service.ResumeCompilationService;
import com.jobos.resume.service.ResumeTailoringService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class ResumeTailoringServiceTest {
    private ResumeRepository resumeRepository;
    private JobRepository jobRepository;
    private AtsScoringService atsScoringService;
    private ResumeTailoringService service;
    private final AiHub aiHub = mock(AiHub.class);
    private final ResumeCompilationService compiler = mock(ResumeCompilationService.class);

    @BeforeEach
    void setUp() {
        resumeRepository = mock(ResumeRepository.class);
        jobRepository = mock(JobRepository.class);
        atsScoringService = mock(AtsScoringService.class);
        service = new ResumeTailoringService(
                aiHub, new ObjectMapper(), atsScoringService, resumeRepository,
                mock(ResumeEmbeddingDao.class), jobRepository, mock(LatexResumeTemplateService.class),
                compiler, mock(ObjectStorageService.class), mock(MetricsService.class),
                mock(NotificationService.class));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void rejectsTwoLowerScoringDraftsBeforeCompiling(boolean hasJobEmbedding) throws Exception {
        var user = UUID.randomUUID();
        var jobId = UUID.randomUUID();
        var master = Resume.builder().id(UUID.randomUUID()).userId(user).rawText("Java developer").build();
        var job = com.jobos.jobs.entity.Job.builder().id(jobId).description("Java developer").build();
        when(resumeRepository.findFirstByUserIdAndTypeAndIsActiveTrueOrderByCreatedAtDesc(user, Resume.Type.MASTER))
                .thenReturn(Optional.of(master));
        when(jobRepository.findVisibleById(jobId, user)).thenReturn(Optional.of(job));
        var criteria = new AtsScoringService.Criteria(null, null);
        when(atsScoringService.prepareCriteria(job, user)).thenReturn(hasJobEmbedding
                ? new AtsScoringService.Criteria(null, new float[]{1f}) : criteria);
        var baseline = mock(com.jobos.jobs.dto.AtsScoreResult.class);
        var draft = mock(com.jobos.jobs.dto.AtsScoreResult.class);
        when(baseline.totalScore()).thenReturn(75);
        when(baseline.matchedSkills()).thenReturn(java.util.List.of("Java"));
        when(baseline.missingSkills()).thenReturn(java.util.List.of("Kafka"));
        when(draft.matchedSkills()).thenReturn(java.util.List.of("SQL"));
        when(draft.totalScore()).thenReturn(62);
        when(atsScoringService.scoreWithCriteria(any(), eq(criteria))).thenReturn(baseline, draft, draft);
        when(resumeRepository.saveAndFlush(any(Resume.class))).thenAnswer(call -> call.getArgument(0));
        var content = new ObjectMapper().readTree("""
                {"fullName":"Candidate","summary":"Developer","skills":["Java"],"experience":[],"educationLines":[]}
                """);
        when(aiHub.generateJson(any(), anyString(), anyString())).thenReturn(content);
        when(compiler.compile(anyString())).thenReturn(new ResumeCompilationService.CompilationResult(
                Optional.of(pdfWithText(master.getRawText())), Optional.empty()));
        var response = service.tailorResumeForJob(user, jobId);
        org.junit.jupiter.api.Assertions.assertEquals(75, response.atsAfter());
        org.junit.jupiter.api.Assertions.assertEquals(response.atsBefore(), response.atsAfter());
        org.junit.jupiter.api.Assertions.assertTrue(response.latexSource().contains(master.getRawText()));
        org.junit.jupiter.api.Assertions.assertFalse(response.latexSource().contains("Candidate"));
        verify(aiHub, times(2)).generateJson(any(), anyString(), anyString());
        verify(atsScoringService, times(3)).scoreWithCriteria(any(), eq(criteria));
        verify(aiHub, never()).embed(any(), anyString());
        verify(compiler).compile(response.latexSource());
        var saved = org.mockito.ArgumentCaptor.forClass(Resume.class);
        verify(resumeRepository).save(saved.capture());
        var metadata = saved.getValue().getExtractedJson();
        org.junit.jupiter.api.Assertions.assertEquals("Java", metadata.at("/atsMatchedSkills/0").asText());
        org.junit.jupiter.api.Assertions.assertEquals("Kafka", metadata.at("/atsMissingSkills/0").asText());
    }

    @Test
    void rejectsMissingUnreadableOrIncompleteArtifacts() throws Exception {
        var required = java.util.List.of("Java developer", "Built payment systems");
        var pdf = pdfWithText("Java developer");
        assertThrows(AuthException.class, () -> new ResumeCompilationService.CompilationResult(
                Optional.of(pdf), Optional.empty()).validateForApplication(required));
        assertThrows(AuthException.class, () -> new ResumeCompilationService.CompilationResult(
                Optional.empty(), Optional.empty()).validateForApplication(required));
        assertThrows(AuthException.class, () -> new ResumeCompilationService.CompilationResult(
                Optional.of(new byte[]{1, 2}), Optional.empty()).validateForApplication(required));
        try (var doc = new org.apache.poi.xwpf.usermodel.XWPFDocument(); var bytes = new java.io.ByteArrayOutputStream()) {
            doc.createParagraph().createRun().setText("Wrong role");
            doc.write(bytes);
            assertThrows(AuthException.class, () -> new ResumeCompilationService.CompilationResult(
                    Optional.of(pdf), Optional.of(bytes.toByteArray())).validateForApplication(java.util.List.of("Java developer")));
        }
    }

    private byte[] pdfWithText(String text) throws Exception {
        try (var doc = new org.apache.pdfbox.pdmodel.PDDocument(); var bytes = new java.io.ByteArrayOutputStream()) {
            var page = new org.apache.pdfbox.pdmodel.PDPage();
            doc.addPage(page);
            try (var stream = new org.apache.pdfbox.pdmodel.PDPageContentStream(doc, page)) {
                stream.beginText();
                stream.setFont(new org.apache.pdfbox.pdmodel.font.PDType1Font(
                        org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName.HELVETICA), 12);
                stream.newLineAtOffset(50, 750);
                stream.showText(text);
                stream.endText();
            }
            doc.save(bytes);
            return bytes.toByteArray();
        }
    }

    @Test
    void doesNotTailorAJobThatIsNotPublicOrOwnedByTheUser() {
        UUID userId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        Resume master = Resume.builder().id(UUID.randomUUID()).userId(userId).type(Resume.Type.MASTER)
                .version(1).rawText("A real resume with at least some text").isActive(true)
                .createdAt(Instant.now()).build();
        when(resumeRepository.findFirstByUserIdAndTypeAndIsActiveTrueOrderByCreatedAtDesc(userId, Resume.Type.MASTER))
                .thenReturn(Optional.of(master));
        when(jobRepository.findVisibleById(jobId, userId)).thenReturn(Optional.empty());

        assertThrows(AuthException.class, () -> service.tailorResumeForJob(userId, jobId));
        verify(atsScoringService, never()).score(any(), any());
        verify(resumeRepository, never()).save(any());
    }
}
