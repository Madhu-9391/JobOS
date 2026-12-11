package com.jobos.interviewprep.service;

import com.jobos.common.exception.AuthException;
import com.jobos.common.messaging.RabbitMqConfig;
import com.jobos.interviewprep.entity.InterviewPrep;
import com.jobos.interviewprep.messaging.GenerateInterviewPrepMessage;
import com.jobos.interviewprep.repository.InterviewPrepRepository;
import com.jobos.jobs.repository.JobRepository;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import lombok.RequiredArgsConstructor;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class InterviewPrepService {

    private final InterviewPrepRepository interviewPrepRepository;
    private final JobRepository jobRepository;
    private final RabbitTemplate rabbitTemplate;

    @Transactional
    public InterviewPrep requestGeneration(UUID userId, UUID jobId) {
        if (!jobRepository.existsById(jobId)) {
            throw new AuthException("JOB_NOT_FOUND", "Job not found");
        }

        InterviewPrep interviewPrep = InterviewPrep.builder()
                .userId(userId)
                .jobId(jobId)
                .status(InterviewPrep.Status.PENDING)
                .questions(JsonNodeFactory.instance.arrayNode())
                .createdAt(Instant.now())
                .build();
        interviewPrep = interviewPrepRepository.save(interviewPrep);

        GenerateInterviewPrepMessage message = new GenerateInterviewPrepMessage(
                UUID.randomUUID(), userId, jobId, interviewPrep.getId());

        rabbitTemplate.convertAndSend(
                RabbitMqConfig.AGENTS_EXCHANGE, RabbitMqConfig.INTERVIEW_COACH_ROUTING_KEY, message);

        return interviewPrep;
    }

    @Transactional(readOnly = true)
    public InterviewPrep getOwned(UUID userId, UUID id) {
        return interviewPrepRepository.findByIdAndUserId(id, userId)
                .orElseThrow(() -> new AuthException("INTERVIEW_PREP_NOT_FOUND", "Interview prep not found"));
    }
}
