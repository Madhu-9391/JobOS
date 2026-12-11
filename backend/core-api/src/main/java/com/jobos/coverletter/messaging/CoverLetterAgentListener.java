package com.jobos.coverletter.messaging;

import com.jobos.common.ai.AiCallContext;
import com.jobos.common.ai.AiHub;
import com.jobos.common.ai.AiTaskType;
import com.jobos.common.messaging.RabbitMqConfig;
import com.jobos.common.storage.ObjectStorageService;
import com.jobos.coverletter.entity.CoverLetter;
import com.jobos.coverletter.repository.CoverLetterRepository;
import com.jobos.coverletter.service.CoverLetterTemplateService;
import com.jobos.jobs.entity.Job;
import com.jobos.jobs.repository.JobRepository;
import com.jobos.resume.entity.Resume;
import com.jobos.resume.repository.ResumeRepository;
import com.jobos.resume.service.ResumeCompilationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

/**
 * Same shape as ResumeTailorAgentListener: independently retryable via the bounded Spring
 * Retry + DLQ setup in RabbitMqConfig, its own queue, same exchange. This is what makes
 * "Module 13 agents" a real, repeated pattern rather than a one-off — a third agent
 * (interview-coach, say) would look identical to this one structurally.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class CoverLetterAgentListener {

    private static final String COVER_LETTER_SYSTEM_PROMPT = """
            You write a concise, specific cover letter (250-350 words) for a job application.
            Use only real facts from the candidate's resume below — never invent employers,
            skills, or achievements. Reference the specific role and company. Professional but
            not stiff. Three to four short paragraphs. Do not include a greeting salutation or
            sign-off (those are added separately) — just the letter body itself.
            """;

    private final AiHub aiHub;
    private final CoverLetterRepository coverLetterRepository;
    private final ResumeRepository resumeRepository;
    private final JobRepository jobRepository;
    private final CoverLetterTemplateService templateService;
    private final ResumeCompilationService compilationService;
    private final ObjectStorageService objectStorageService;
    private final com.jobos.notification.service.NotificationService notificationService;
    private final com.jobos.auth.repository.UserRepository userRepository;

    @Value("${jobos.minio.cover-letter-bucket}")
    private String coverLetterBucket;

    @RabbitListener(queues = RabbitMqConfig.COVER_LETTER_QUEUE)
    @Transactional
    public void handle(GenerateCoverLetterMessage message) {
        log.info("Cover letter agent: generating for user {} / job {}", message.userId(), message.jobId());

        CoverLetter coverLetter = coverLetterRepository.findByIdForUpdate(message.coverLetterId()).orElse(null);
        if (coverLetter == null) {
            log.warn("Cover letter record {} not found - message dropped", message.coverLetterId());
            return;
        }
        if (coverLetter.getStatus() != CoverLetter.Status.PENDING) {
            log.info("Cover letter {} is already terminal ({}); skipping duplicate delivery",
                    message.coverLetterId(), coverLetter.getStatus());
            return;
        }
        if (!coverLetter.getUserId().equals(message.userId()) || !coverLetter.getJobId().equals(message.jobId())) {
            log.warn("Cover letter message ownership/job mismatch for record {}", message.coverLetterId());
            return;
        }

        try {
            Resume masterResume = resumeRepository
                    .findFirstByUserIdAndTypeAndIsActiveTrueOrderByCreatedAtDesc(message.userId(), Resume.Type.MASTER)
                    .orElseThrow(() -> new IllegalStateException("No master resume on file"));

            Job job = jobRepository.findVisibleById(message.jobId(), message.userId())
                    .orElseThrow(() -> new IllegalStateException("Job not found"));

            String userPrompt = "CANDIDATE RESUME:\n" + masterResume.getRawText()
                    + "\n\nJOB TITLE: " + job.getTitle()
                    + "\nCOMPANY: " + job.getCompany()
                    + "\nJOB DESCRIPTION:\n" + job.getDescription();

            String bodyText = aiHub.chat(AiCallContext.of(AiTaskType.COVER_LETTER, message.userId()), COVER_LETTER_SYSTEM_PROMPT,
                    java.util.List.of(java.util.Map.of("role", "user", "content", userPrompt)));

            coverLetter.setContent(bodyText);

            String fullName = userRepository.findById(message.userId())
                    .map(com.jobos.auth.entity.User::getFullName)
                    .orElse(extractNameGuess(masterResume.getRawText()));
            String latexSource = templateService.buildLatexSource(fullName, job.getCompany(), job.getTitle(), bodyText);
            ResumeCompilationService.CompilationResult compiled = compilationService.compile(latexSource);

            if (compiled.pdf().isPresent()) {
                String pdfKey = "cover-letters/%s/%s.pdf".formatted(message.userId(), coverLetter.getId());
                objectStorageService.upload(coverLetterBucket, pdfKey, compiled.pdf().get(), "application/pdf");
                coverLetter.setPdfObjectKey(pdfKey);
            } else {
                log.warn("PDF compilation unavailable for cover letter {} — Tectonic may not be installed", coverLetter.getId());
            }

            coverLetter.setStatus(CoverLetter.Status.COMPLETE);
            coverLetter.setCompletedAt(Instant.now());
            coverLetterRepository.save(coverLetter);

            notificationService.create(message.userId(), "COVER_LETTER_READY",
                    "Cover letter ready for " + job.getTitle() + " at " + job.getCompany(),
                    null, "/jobs");

        } catch (Exception e) {
            log.error("Cover letter agent failed for {}: {}", message.coverLetterId(), e.getMessage(), e);
            coverLetter.setStatus(CoverLetter.Status.FAILED);
            coverLetter.setError(e.getMessage());
            coverLetter.setCompletedAt(Instant.now());
            coverLetterRepository.save(coverLetter);
            throw e; // rethrow so RabbitMQ's bounded retry + DLQ (see RabbitMqConfig) still applies
        }
    }

    /**
     * Fallback only, for the edge case where the user row can't be found (shouldn't normally
     * happen given the FK from cover_letters to users, but defensive rather than failing the
     * whole generation over a missing name). The real name always comes from User.fullName
     * now - this used to be the primary path before that lookup existed, which meant every
     * cover letter's signature was a guess from the first line of resume text rather than the
     * actual name on file.
     */
    private String extractNameGuess(String resumeText) {
        String firstLine = resumeText.strip().split("\\r?\\n", 2)[0].strip();
        return firstLine.length() <= 60 ? firstLine : "Candidate";
    }
}
