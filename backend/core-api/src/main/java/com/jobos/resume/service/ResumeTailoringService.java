package com.jobos.resume.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.jobos.common.ai.AiCallContext;
import com.jobos.common.ai.AiHub;
import com.jobos.common.ai.AiTaskType;
import com.jobos.common.exception.AuthException;
import com.jobos.common.storage.ObjectStorageService;
import com.jobos.jobs.dto.AtsScoreResult;
import com.jobos.jobs.entity.Job;
import com.jobos.jobs.repository.JobRepository;
import com.jobos.jobs.service.AtsScoringService;
import com.jobos.jobs.dto.AtsScoreResult;
import com.jobos.resume.dto.TailoredResumeContent;
import com.jobos.resume.dto.TailoredResumeResponse;
import com.jobos.resume.entity.Resume;
import com.jobos.resume.repository.ResumeEmbeddingDao;
import com.jobos.resume.repository.ResumeRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.StreamSupport;

@Service
@RequiredArgsConstructor
@Slf4j
public class ResumeTailoringService {

    private static final String TAILORING_SYSTEM_PROMPT = """
            You rewrite a resume to target a specific job description. Follow these rules strictly:
            - Use the XYZ format for bullets: "Accomplished [X] as measured by [Y], by doing [Z]."
            - Apply the STAR method's substance (Situation/Task/Action/Result) even in compact bullets.
            - Use strong action verbs. Prioritize impact and quantifiable results already present in
              the source resume.
            - Naturally incorporate keywords and phrasing from the job description WITHOUT inventing
              skills, employers, titles, dates, or accomplishments that are not in the source resume.
              You may rephrase and reorder; you may never fabricate.
            - Keep every company, title, and date range from the source resume exactly as given.
            Respond with ONLY a JSON object, no markdown, no commentary, matching exactly this shape:
            {
              "fullName": "string",
              "contactLine": "string",
              "summary": "string (2-3 sentences, tailored to this role)",
              "skills": ["string", ...],
              "experience": [
                {"company": "string", "title": "string", "dates": "string", "bullets": ["string", ...]}
              ],
              "educationLines": ["string", ...],
              "addedKeywords": ["string", ... keywords newly emphasized for this JD],
              "removedKeywords": ["string", ... keywords from the master resume de-emphasized here]
            }
            """;

    private final AiHub aiHub;
    private final ObjectMapper objectMapper;
    private final AtsScoringService atsScoringService;
    private final ResumeRepository resumeRepository;
    private final ResumeEmbeddingDao embeddingDao;
    private final JobRepository jobRepository;
    private final LatexResumeTemplateService latexResumeTemplateService;
    private final ResumeCompilationService resumeCompilationService;
    private final ObjectStorageService objectStorageService;
    private final com.jobos.common.metrics.MetricsService metricsService;
    private final com.jobos.notification.service.NotificationService notificationService;

    @Value("${jobos.minio.resume-bucket}")
    private String resumeBucket;

    @Transactional
    public TailoredResumeResponse tailorResumeForJob(UUID userId, UUID jobId) {
        io.micrometer.core.instrument.Timer.Sample timerSample = metricsService.startTimer();

        Resume masterResume = resumeRepository
                .findFirstByUserIdAndTypeAndIsActiveTrueOrderByCreatedAtDesc(userId, Resume.Type.MASTER)
                .orElseThrow(() -> new AuthException("NO_MASTER_RESUME", "Upload a master resume first"));

        Job job = jobRepository.findVisibleById(jobId, userId)
                .orElseThrow(() -> new AuthException("JOB_NOT_FOUND", "Job not found"));

        var criteria = atsScoringService.prepareCriteria(job, userId);
        if (criteria.jobEmbedding() != null && !atsScoringService.restoreMissingEmbedding(masterResume)
                && embeddingDao.findEmbedding(masterResume.getId()).isEmpty()) {
            criteria = new AtsScoringService.Criteria(criteria.keywords(), null, criteria.job());
        }
        AtsScoreResult baseline = atsScoringService.scoreWithCriteria(masterResume, criteria);
        int atsBefore = baseline.totalScore();

        TailoredResumeContent content = generateTailoredContent(masterResume, job);
        String tailoredRawText = flattenToPlainText(content);

        Optional<Resume> previousTailored = resumeRepository
                .findByUserIdAndTypeOrderByVersionDesc(userId, Resume.Type.TAILORED)
                .stream()
                .filter(r -> jobId.equals(r.getJobId()) && r.isActive())
                .findFirst();

        previousTailored.ifPresent(prev -> {
            prev.setActive(false);
            resumeRepository.save(prev);
        });

        int nextVersion = previousTailored.map(r -> r.getVersion() + 1).orElse(1);

        Resume tailored = Resume.builder()
                .userId(userId)
                .type(Resume.Type.TAILORED)
                .jobId(jobId)
                .version(nextVersion)
                .parentResumeId(previousTailored.map(Resume::getId).orElse(masterResume.getId()))
                .rawText(tailoredRawText)
                .extractedJson(toExtractedJson(content))
                .isActive(true)
                .createdAt(Instant.now())
                .build();

        tailored = resumeRepository.saveAndFlush(tailored);

        var candidateScore = scoreCandidate(tailored, criteria);
        if (candidateScore.isEmpty() || candidateScore.get().totalScore() < atsBefore) {
            content = generateTailoredContent(masterResume, job);
            tailored.setRawText(flattenToPlainText(content));
            tailored.setExtractedJson(toExtractedJson(content));
            candidateScore = scoreCandidate(tailored, criteria);
        }
        var accepted = candidateScore.filter(score -> score.totalScore() > atsBefore).orElse(baseline);
        int atsAfter = accepted.totalScore();
        boolean useOriginal = atsAfter == atsBefore;
        if (useOriginal) {
            tailored.setRawText(masterResume.getRawText());
            tailored.setExtractedJson(masterResume.getExtractedJson() == null
                    ? objectMapper.createObjectNode() : masterResume.getExtractedJson().deepCopy());
            embeddingDao.copyEmbedding(masterResume.getId(), tailored.getId());
        }
        tailored.setAtsScore(atsAfter);
        var comparison = tailored.getExtractedJson().deepCopy();
        var metadata = (com.fasterxml.jackson.databind.node.ObjectNode) comparison;
        metadata.put("baselineMasterId", masterResume.getId().toString());
        metadata.put("baselineAtsScore", atsBefore);
        metadata.set("atsMatchedSkills", objectMapper.valueToTree(accepted.matchedSkills()));
        metadata.set("atsMissingSkills", objectMapper.valueToTree(accepted.missingSkills()));
        metadata.put("usedOriginalContent", useOriginal);
        tailored.setExtractedJson(metadata);

        String latexSource = useOriginal
                ? "\\documentclass{article}\n\\begin{document}\n"
                    + masterResume.getRawText().lines().map(com.jobos.common.latex.LatexEscaper::escape)
                        .collect(java.util.stream.Collectors.joining("\n\\par\n"))
                    + "\n\\end{document}\n"
                : latexResumeTemplateService.buildLatexSource(userId, content);
        tailored.setLatexSource(latexSource);

        ResumeCompilationService.CompilationResult compiled = resumeCompilationService.compile(latexSource);
        List<String> requiredText = useOriginal ? masterResume.getRawText().lines().toList() : contentFragments(content);
        compiled.validateForApplication(requiredText);

        String pdfKey = null;
        String docxKey = null;
        if (compiled.pdf().isPresent()) {
            pdfKey = "resumes/%s/%s.pdf".formatted(userId, tailored.getId());
            objectStorageService.upload(resumeBucket, pdfKey, compiled.pdf().get(), "application/pdf");
            tailored.setPdfObjectKey(pdfKey);
        } else {
            log.warn("PDF compilation unavailable for resume {} — Tectonic may not be installed", tailored.getId());
        }
        if (compiled.docx().isPresent()) {
            docxKey = "resumes/%s/%s.docx".formatted(userId, tailored.getId());
            objectStorageService.upload(resumeBucket, docxKey,
                    compiled.docx().get(), "application/vnd.openxmlformats-officedocument.wordprocessingml.document");
            tailored.setDocxObjectKey(docxKey);
        } else {
            log.warn("DOCX conversion unavailable for resume {} — Pandoc may not be installed", tailored.getId());
        }

        resumeRepository.save(tailored);

        metricsService.stopTimer(timerSample, "jobos.resume.tailoring.duration");
        metricsService.recordResumeTailored(atsAfter >= 85);
        notificationService.create(userId, "RESUME_READY",
                (useOriginal ? "Original resume retained for " : "Resume tailored for ") + job.getTitle() + " at " + job.getCompany(),
                "ATS score: " + atsBefore + " → " + atsAfter, "/jobs");

        return new TailoredResumeResponse(
                tailored.getId(),
                tailored.getVersion(),
                tailored.getParentResumeId(),
                atsBefore,
                atsAfter,
                useOriginal ? List.of() : content.addedKeywords(),
                useOriginal ? List.of() : content.removedKeywords(),
                pdfKey != null ? objectStorageService.presignedDownloadUrl(resumeBucket, pdfKey) : null,
                docxKey != null ? objectStorageService.presignedDownloadUrl(resumeBucket, docxKey) : null,
                latexSource
        );
    }

    /** Rollback: reactivate an older tailored version, deactivating whatever is currently active for that job. */
    @Transactional
    public void rollbackToVersion(UUID userId, UUID resumeId) {
        Resume target = resumeRepository.findById(resumeId)
                .filter(r -> r.getUserId().equals(userId) && r.getType() == Resume.Type.TAILORED)
                .orElseThrow(() -> new AuthException("RESUME_NOT_FOUND", "Tailored resume version not found"));

        resumeRepository.findByUserIdAndTypeOrderByVersionDesc(userId, Resume.Type.TAILORED).stream()
                .filter(r -> r.getJobId().equals(target.getJobId()) && r.isActive())
                .forEach(r -> {
                    r.setActive(false);
                    resumeRepository.save(r);
                });

        target.setActive(true);
        resumeRepository.save(target);
    }

    private Optional<AtsScoreResult> scoreCandidate(Resume candidate, AtsScoringService.Criteria criteria) {
        if (criteria.jobEmbedding() != null) {
            float[] vector;
            try {
                vector = aiHub.embed(AiCallContext.of(AiTaskType.EMBEDDING, candidate.getUserId()), candidate.getRawText());
            } catch (RuntimeException unavailable) {
                log.warn("Could not compute a comparable embedding for resume {}", candidate.getId());
                return Optional.empty();
            }
            embeddingDao.updateEmbedding(candidate.getId(), vector);
        }
        return Optional.of(atsScoringService.scoreWithCriteria(candidate, criteria));
    }

    private TailoredResumeContent generateTailoredContent(Resume masterResume, Job job) {
        String userPrompt = """
                MASTER RESUME:
                %s

                JOB DESCRIPTION:
                %s
                """.formatted(masterResume.getRawText(), job.getDescription());

        JsonNode result = aiHub.generateJson(AiCallContext.of(AiTaskType.RESUME_TAILORING, masterResume.getUserId()), TAILORING_SYSTEM_PROMPT, userPrompt);
        return objectMapper.convertValue(result, TailoredResumeContent.class);
    }

    private List<String> contentFragments(TailoredResumeContent content) {
        List<String> fragments = new ArrayList<>();
        fragments.add(content.fullName());
        fragments.add(content.contactLine());
        fragments.add(content.summary());
        fragments.addAll(content.skills());
        for (var entry : content.experience()) {
            fragments.add(entry.title());
            fragments.add(entry.company());
            fragments.add(entry.dates());
            fragments.addAll(entry.bullets());
        }
        fragments.addAll(content.educationLines());
        return fragments;
    }

    private String flattenToPlainText(TailoredResumeContent content) {
        StringBuilder sb = new StringBuilder();
        sb.append(content.fullName()).append("\n").append(content.contactLine()).append("\n\n");
        sb.append(content.summary()).append("\n\n");
        sb.append("Skills: ").append(String.join(", ", content.skills())).append("\n\n");
        for (var job : content.experience()) {
            sb.append(job.title()).append(", ").append(job.company()).append(" (").append(job.dates()).append(")\n");
            for (String bullet : job.bullets()) {
                sb.append("- ").append(bullet).append("\n");
            }
            sb.append("\n");
        }
        sb.append(String.join("\n", content.educationLines()));
        return sb.toString();
    }

    private JsonNode toExtractedJson(TailoredResumeContent content) {
        ArrayNode skillsArray = objectMapper.createArrayNode();
        content.skills().forEach(skillsArray::add);
        return objectMapper.createObjectNode().set("skills", skillsArray);
    }
}
