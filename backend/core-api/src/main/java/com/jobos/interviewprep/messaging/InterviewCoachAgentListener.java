package com.jobos.interviewprep.messaging;

import com.fasterxml.jackson.databind.JsonNode;
import com.jobos.common.ai.AiCallContext;
import com.jobos.common.ai.AiHub;
import com.jobos.common.ai.AiTaskType;
import com.jobos.common.messaging.RabbitMqConfig;
import com.jobos.interviewprep.entity.InterviewPrep;
import com.jobos.interviewprep.repository.InterviewPrepRepository;
import com.jobos.jobs.entity.Job;
import com.jobos.jobs.repository.JobRepository;
import com.jobos.notification.service.NotificationService;
import com.jobos.resume.entity.Resume;
import com.jobos.resume.repository.ResumeRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

/**
 * Same shape as ResumeTailorAgentListener and CoverLetterAgentListener: own queue, bounded
 * retry + DLQ via RabbitMqConfig, independently retryable. Three agents in, this is now a
 * genuinely repeated pattern rather than a one-off — exactly what Module 13 called for.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class InterviewCoachAgentListener {

    private static final String INTERVIEW_PREP_SYSTEM_PROMPT = """
            You generate mock interview questions tailored to a specific candidate and job.
            Produce 8 questions total: 5 behavioral, 3 technical, grounded in the actual job
            description and the candidate's actual resume (reference real skills/experience
            from their background where it makes a question more specific, but never invent
            facts about them). For each question, include a one-sentence tip on what a strong
            answer would cover. Respond with ONLY a JSON object, no markdown, no commentary:
            {
              "questions": [
                {"question": "string", "category": "BEHAVIORAL"|"TECHNICAL", "tip": "string"}
              ]
            }
            """;

    private final AiHub aiHub;
    private final InterviewPrepRepository interviewPrepRepository;
    private final ResumeRepository resumeRepository;
    private final JobRepository jobRepository;
    private final NotificationService notificationService;

    @RabbitListener(queues = RabbitMqConfig.INTERVIEW_COACH_QUEUE)
    @Transactional
    public void handle(GenerateInterviewPrepMessage message) {
        log.info("Interview coach agent: generating for user {} / job {}", message.userId(), message.jobId());

        InterviewPrep prep = interviewPrepRepository.findById(message.interviewPrepId()).orElse(null);
        if (prep == null) {
            log.warn("Interview prep record {} not found - message dropped", message.interviewPrepId());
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

            JsonNode result = aiHub.generateJson(AiCallContext.of(AiTaskType.INTERVIEW_PREP, message.userId()), INTERVIEW_PREP_SYSTEM_PROMPT, userPrompt);
            JsonNode questions = result.path("questions");

            prep.setQuestions(questions);
            prep.setStatus(InterviewPrep.Status.COMPLETE);
            prep.setCompletedAt(Instant.now());
            interviewPrepRepository.save(prep);

            notificationService.create(message.userId(), "INTERVIEW_PREP_READY",
                    "Interview prep ready for " + job.getTitle() + " at " + job.getCompany(),
                    questions.size() + " tailored questions generated", "/jobs");

        } catch (Exception e) {
            log.error("Interview coach agent failed for {}: {}", message.interviewPrepId(), e.getMessage(), e);
            prep.setStatus(InterviewPrep.Status.FAILED);
            prep.setError(e.getMessage());
            prep.setCompletedAt(Instant.now());
            interviewPrepRepository.save(prep);
            throw e; // rethrow so RabbitMQ's bounded retry + DLQ (see RabbitMqConfig) still applies
        }
    }
}
