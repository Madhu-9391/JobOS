package com.jobos.jobs;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobos.common.ai.AiCallContext;
import com.jobos.common.ai.AiHub;
import com.jobos.jobs.dto.AtsScoreResult;
import com.jobos.jobs.entity.Job;
import com.jobos.jobs.service.AtsScoringService;
import com.jobos.resume.entity.Resume;
import com.jobos.resume.repository.ResumeEmbeddingDao;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AtsScoringServiceTest {

    private AiHub aiHub;
    private ResumeEmbeddingDao embeddingDao;
    private com.jobos.common.metrics.MetricsService metricsService;
    private AtsScoringService atsScoringService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        aiHub = mock(AiHub.class);
        embeddingDao = mock(ResumeEmbeddingDao.class);
        metricsService = mock(com.jobos.common.metrics.MetricsService.class);
        atsScoringService = new AtsScoringService(aiHub, objectMapper, embeddingDao, metricsService);
    }

    private Resume resumeWithSkills(String... skills) throws Exception {
        String skillsJson = objectMapper.writeValueAsString(skills);
        JsonNode extracted = objectMapper.readTree(
                "{\"skills\": " + skillsJson + ", \"yearsExperience\": 5, \"educationLevel\": \"bachelors\"}");
        return Resume.builder().userId(java.util.UUID.randomUUID())
                .id(UUID.randomUUID())
                .userId(UUID.randomUUID())
                .type(Resume.Type.MASTER)
                .rawText("dummy resume text")
                .extractedJson(extracted)
                .createdAt(Instant.now())
                .build();
    }

    private Job dummyJob() {
        return Job.builder()
                .id(UUID.randomUUID())
                .source("manual")
                .sourceJobId(UUID.randomUUID().toString())
                .title("Backend Engineer")
                .company("Acme")
                .description("We need Java, Spring Boot, and PostgreSQL experience.")
                .applyUrl("https://example.com/apply")
                .scrapedAt(Instant.now())
                .createdAt(Instant.now())
                .updatedAt(Instant.now())
                .build();
    }

    private void stubAssessments(JsonNode jdKeywords, int contextualScore) throws Exception {
        JsonNode context = objectMapper.readTree("""
                {"score": %d, "rationale": "Relevant delivery experience supports the role requirements."}
                """.formatted(contextualScore));
        when(aiHub.generateJsonValidated(any(AiCallContext.class), anyString(), anyString(), any()))
                .thenReturn(jdKeywords, context);
    }

    @Test
    void restoresAMissingResumeEmbeddingAndReusesItForSubsequentRuns() throws Exception {
        Resume resume = resumeWithSkills("Java");
        float[] vector = new float[768];
        vector[0] = 1f;
        when(aiHub.embed(any(), eq(resume.getRawText()))).thenReturn(vector);
        when(embeddingDao.findEmbedding(resume.getId())).thenReturn(java.util.Optional.empty())
                .thenReturn(java.util.Optional.of(vector));
        assertTrue(atsScoringService.restoreMissingEmbedding(resume));
        assertFalse(atsScoringService.restoreMissingEmbedding(resume));
        verify(embeddingDao).updateEmbedding(resume.getId(), vector);
        verify(aiHub).embed(any(), eq(resume.getRawText()));
    }

    @Test
    void perfectSkillMatchScoresGreenPriority() throws Exception {
        Resume resume = resumeWithSkills("Java", "Spring Boot", "PostgreSQL");
        Job job = dummyJob();

        JsonNode jdKeywords = objectMapper.readTree("""
                {"requiredSkills": ["Java", "Spring Boot", "PostgreSQL"], "preferredSkills": [],
                 "yearsExperience": 3, "educationLevel": "bachelors", "tools": []}
                """);
        stubAssessments(jdKeywords, 55);
        when(aiHub.embed(any(AiCallContext.class), anyString())).thenReturn(new float[]{1f, 0f});
        when(embeddingDao.cosineDistance(any(), any(float[].class))).thenReturn(0.1); // high similarity

        AtsScoreResult result = atsScoringService.score(resume, job);

        assertEquals(3, result.matchedSkills().size());
        assertTrue(result.missingSkills().isEmpty());
        assertEquals("GREEN", result.priority());
        assertTrue(result.totalScore() >= 75);
        assertEquals(55, result.contextualScore());
        assertTrue(result.contextualRationale().contains("Relevant delivery"));
    }

    @Test
    void noSkillOverlapScoresLowerAndListsMissingSkills() throws Exception {
        Resume resume = resumeWithSkills("Python", "Django");
        Job job = dummyJob();

        JsonNode jdKeywords = objectMapper.readTree("""
                {"requiredSkills": ["Java", "Spring Boot", "PostgreSQL"], "preferredSkills": [],
                 "yearsExperience": 3, "educationLevel": "bachelors", "tools": []}
                """);
        stubAssessments(jdKeywords, 12);
        when(embeddingDao.cosineDistance(any(), any(float[].class))).thenReturn(1.5); // low similarity

        AtsScoreResult result = atsScoringService.score(resume, job);

        assertTrue(result.matchedSkills().isEmpty());
        assertEquals(3, result.missingSkills().size());
        assertEquals("RED", result.priority());
    }

    @Test
    void embeddingFailureDegradesGracefullyToZeroSemanticScore() throws Exception {
        Resume resume = resumeWithSkills("Java", "Spring Boot", "PostgreSQL");
        Job job = dummyJob();

        JsonNode jdKeywords = objectMapper.readTree("""
                {"requiredSkills": ["Java"], "preferredSkills": [],
                 "yearsExperience": null, "educationLevel": null, "tools": []}
                """);
        stubAssessments(jdKeywords, 30);
        when(aiHub.embed(any(AiCallContext.class), anyString())).thenReturn(new float[]{0.1f, 0.2f});
        when(embeddingDao.cosineDistance(any(), any(float[].class))).thenThrow(new RuntimeException("Ollama unreachable"));

        AtsScoreResult result = atsScoringService.score(resume, job);

        assertEquals(0, result.semanticScore());
        // Contextual and fit scores should still be computed despite the embedding failure.
        assertTrue(result.totalScore() > 0);
    }

    @Test
    void contextualEvidenceDrivesTheAtsTotalInsteadOfExactKeywordOverlap() throws Exception {
        Resume resume = resumeWithSkills("Java", "Spring Boot", "PostgreSQL");
        Job job = dummyJob();
        JsonNode jdKeywords = objectMapper.readTree("""
                {"requiredSkills": ["Java", "Spring Boot", "PostgreSQL"], "preferredSkills": [],
                 "yearsExperience": 3, "educationLevel": "bachelors", "tools": []}
                """);
        stubAssessments(jdKeywords, 10);
        when(aiHub.embed(any(AiCallContext.class), anyString())).thenReturn(new float[]{1f, 0f});
        when(embeddingDao.cosineDistance(any(), any(float[].class))).thenReturn(1.0);

        AtsScoreResult result = atsScoringService.score(resume, job);

        assertEquals(45, result.keywordScore());
        assertEquals(10, result.contextualScore());
        assertEquals(25, result.totalScore());
    }
}
