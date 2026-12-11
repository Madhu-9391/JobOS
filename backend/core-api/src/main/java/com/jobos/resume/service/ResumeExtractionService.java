package com.jobos.resume.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.jobos.common.ai.AiCallContext;
import com.jobos.common.ai.AiHub;
import com.jobos.common.ai.AiTaskType;
import com.jobos.resume.entity.Resume;
import com.jobos.resume.repository.ResumeEmbeddingDao;
import com.jobos.resume.repository.ResumeRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class ResumeExtractionService {

    private static final String EXTRACTION_SYSTEM_PROMPT = """
            You extract structured information from a resume's plain text. Respond with ONLY a
            JSON object, no markdown, no commentary, matching exactly this shape:
            {
              "skills": ["string", ...],
              "projects": ["short description", ...],
              "experience": [{"company": "string", "title": "string", "years": <number>}],
              "education": [{"degree": "string", "institution": "string"}],
              "yearsExperience": <integer total years of professional experience>,
              "educationLevel": "<none|bachelors|masters|phd>",
              "achievements": ["string", ...],
              "keywords": ["string", ...]
            }
            Extract every explicitly listed skill across ALL categorized skills lines, even if
            not repeated in the summary. Also extract distinct named technologies and concrete
            practices explicitly used in projects or experience (not mere mentions or requirements).
            Do not select only the most relevant skills, impose a top-N limit, or merge different
            technologies. Preserve stated qualifiers such as fundamentals or basic knowledge.
            Never invent skills, employers, experience, or achievements.
            """;

    private final AiHub aiHub;
    private final ResumeRepository resumeRepository;
    private final ResumeEmbeddingDao embeddingDao;
    private final com.fasterxml.jackson.databind.ObjectMapper objectMapper;
    private final ResumeUploadProgressService uploadProgress;

    private JsonNode extract(UUID userId, String rawText, UUID uploadId) {
        uploadProgress.update(uploadId, userId, ResumeUploadProgressService.Stage.ANALYZING);
        var structured = com.jobos.common.ai.StructuredExtraction.structuredResume(objectMapper, rawText);
        if (structured.isPresent()) return structured.get();
        var partial = com.jobos.common.ai.StructuredExtraction.partialResume(objectMapper, rawText);
        try {
            var extracted = aiHub.generateJsonValidated(AiCallContext.of(AiTaskType.RESUME_EXTRACTION, userId),
                    EXTRACTION_SYSTEM_PROMPT, rawText, com.jobos.common.ai.StructuredExtraction::validResume,
                    (provider, fallback) -> {
                        if (fallback) {
                            uploadProgress.update(uploadId, userId, ResumeUploadProgressService.Stage.LOCAL_FALLBACK);
                        } else if ("ollama".equals(provider)) {
                            uploadProgress.update(uploadId, userId, ResumeUploadProgressService.Stage.LOCAL_AI);
                        }
                    });
            return com.jobos.common.ai.ResumeSkillCoverage.merge(objectMapper, extracted, rawText);
        } catch (RuntimeException unavailable) {
            if (partial.isEmpty()) {
                throw new com.jobos.common.ai.AiProvider.AiProviderException(
                        "Resume extraction unavailable. Configure an enabled AI provider or include an explicit Skills section.", unavailable);
            }
            uploadProgress.update(uploadId, userId, ResumeUploadProgressService.Stage.PARTIAL_EXTRACTION);
            log.warn("Using partial deterministic resume extraction; AI unavailable ({})", unavailable.getClass().getSimpleName());
            return partial.get();
        }
    }

    /** Repair stored explicit skills without another AI call or embedding change. */
    @Transactional
    public java.util.Optional<Resume> getMasterWithSkillCoverage(UUID userId) {
        return resumeRepository.findTopByUserIdAndTypeAndIsActiveTrueOrderByCreatedAtDesc(userId, Resume.Type.MASTER)
                .map(resume -> {
                    var corrected = com.jobos.common.ai.ResumeSkillCoverage.merge(objectMapper, resume.getExtractedJson(), resume.getRawText());
                    if (!java.util.Objects.equals(corrected, resume.getExtractedJson())) {
                        resume.setExtractedJson(corrected);
                        resumeRepository.save(resume);
                    }
                    return resume;
                });
    }

    /**
     * Uploads (as pasted plain text) and processes a new master resume: extracts structured
     * data via the LLM, computes an embedding for semantic ATS matching, and deactivates any
     * previous master resume (only one active master resume per user at a time — tailored
     * resumes branch off whichever one is active when they're generated).
     */
    @Transactional
    public Resume uploadMasterResume(UUID userId, String rawText) {
        return uploadMasterResume(userId, rawText, null);
    }

    @Transactional
    public Resume uploadMasterResume(UUID userId, String rawText, UUID uploadId) {
        resumeRepository.findFirstByUserIdAndTypeAndIsActiveTrueOrderByCreatedAtDesc(userId, Resume.Type.MASTER)
                .ifPresent(previous -> {
                    previous.setActive(false);
                    resumeRepository.save(previous);
                });

        JsonNode extracted = extract(userId, rawText, uploadId);

        Resume resume = Resume.builder()
                .userId(userId)
                .type(Resume.Type.MASTER)
                .version(1)
                .rawText(rawText)
                .extractedJson(extracted)
                .isActive(true)
                .createdAt(Instant.now())
                .build();

        // The embedding DAO writes with JDBC, which does not flush pending Hibernate inserts.
        resume = resumeRepository.saveAndFlush(resume);

        try {
            uploadProgress.update(uploadId, userId, ResumeUploadProgressService.Stage.GENERATING_EMBEDDING);
            float[] embedding = aiHub.embed(AiCallContext.of(AiTaskType.EMBEDDING, userId), rawText);
            embeddingDao.updateEmbedding(resume.getId(), embedding);
        } catch (Exception e) {
            // Non-fatal: ATS scoring degrades gracefully to keyword-only matching (semanticScore=0)
            // if the embedding call fails — see AtsScoringService.computeSemanticScore.
            log.warn("Failed to compute embedding for resume {} ({})", resume.getId(), e.getClass().getSimpleName());
        }

        return resume;
    }
}
