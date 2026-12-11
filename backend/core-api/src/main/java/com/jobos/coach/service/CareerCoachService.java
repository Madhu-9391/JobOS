package com.jobos.coach.service;

import com.jobos.application.entity.Application;
import com.jobos.application.repository.ApplicationRepository;
import com.jobos.coach.dto.SkillGapResponse;
import com.jobos.coach.entity.ChatMessage;
import com.jobos.coach.repository.ChatMessageRepository;
import com.jobos.common.ai.AiCallContext;
import com.jobos.common.ai.AiHub;
import com.jobos.common.ai.AiTaskType;
import com.jobos.jobs.entity.JobMatch;
import com.jobos.jobs.repository.JobMatchRepository;
import com.jobos.resume.entity.Resume;
import com.jobos.resume.repository.ResumeRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

/**
 * "RAG" here means something concrete and small, not a vector-DB-and-reranker pipeline: the
 * user's own master resume text, their live application stage counts, and their aggregate
 * missing-skills list get assembled into the system prompt on every turn. That's genuinely
 * enough context for career-coaching conversations (it's the same handful of facts a human
 * career coach would ask for first) without needing semantic retrieval over a large corpus —
 * there isn't one; it's one person's job search.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class CareerCoachService {

    private static final int MAX_HISTORY_TURNS = 20; // keep the context window bounded

    private static final String COACH_SYSTEM_PROMPT_TEMPLATE = """
            You are a candid, encouraging career coach helping someone with their job search.
            You can help with: interview prep (behavioral and technical questions), company
            research angles, resume feedback, cover letter guidance, salary negotiation, offer
            comparison, learning roadmaps, and skill gap analysis. Be specific and actionable,
            not generic. Keep responses focused — a few paragraphs or a short list, not an essay
            — unless the person asks for something longer.

            CONTEXT ABOUT THIS PERSON:
            %s
            """;

    private final AiHub aiHub;
    private final ChatMessageRepository chatMessageRepository;
    private final ResumeRepository resumeRepository;
    private final ApplicationRepository applicationRepository;
    private final JobMatchRepository jobMatchRepository;

    @Transactional
    public ChatMessage chat(UUID userId, String userMessage) {
        String context = buildContext(userId);
        String systemPrompt = COACH_SYSTEM_PROMPT_TEMPLATE.formatted(context);

        List<ChatMessage> history = chatMessageRepository.findByUserIdOrderByCreatedAtAsc(userId);
        List<Map<String, String>> conversation = new ArrayList<>();
        int start = Math.max(0, history.size() - MAX_HISTORY_TURNS);
        for (ChatMessage msg : history.subList(start, history.size())) {
            conversation.add(Map.of(
                    "role", msg.getRole() == ChatMessage.Role.USER ? "user" : "assistant",
                    "content", msg.getContent()
            ));
        }
        conversation.add(Map.of("role", "user", "content", userMessage));

        ChatMessage userChatMessage = ChatMessage.builder()
                .userId(userId).role(ChatMessage.Role.USER).content(userMessage)
                .createdAt(Instant.now()).build();
        chatMessageRepository.save(userChatMessage);

        String reply;
        try {
            reply = aiHub.chat(AiCallContext.of(AiTaskType.CAREER_COACH, userId), systemPrompt, conversation);
        } catch (RuntimeException unavailable) {
            log.warn("Career coach AI unavailable for user {}: {}", userId, unavailable.getMessage());
            reply = "I'm temporarily unable to reach the AI coach. Please retry shortly; in the meantime, focus on the concrete interview topics, resume bullets, and application follow-ups already tracked in JobOS.";
        }

        ChatMessage assistantMessage = ChatMessage.builder()
                .userId(userId).role(ChatMessage.Role.ASSISTANT).content(reply)
                .createdAt(Instant.now()).build();
        return chatMessageRepository.save(assistantMessage);
    }

    @Transactional(readOnly = true)
    public List<ChatMessage> history(UUID userId) {
        return chatMessageRepository.findByUserIdOrderByCreatedAtAsc(userId);
    }

    /**
     * Deterministic, not LLM-generated: counts how often each skill shows up in job_matches'
     * missing_skills across every job scored for this user. Real, reproducible signal about
     * what to learn next, rather than an AI-summarized (and potentially hallucinated) opinion.
     */
    @Transactional(readOnly = true)
    public SkillGapResponse skillGapAnalysis(UUID userId) {
        List<JobMatch> matches = jobMatchRepository.findByUserIdOrderByAtsScoreDesc(userId);
        if (matches.isEmpty()) {
            return new SkillGapResponse(List.of(), 0);
        }

        Map<String, Integer> missingCounts = new HashMap<>();
        for (JobMatch match : matches) {
            if (match.getMissingSkills() == null) continue;
            for (String skill : match.getMissingSkills()) {
                missingCounts.merge(skill, 1, Integer::sum);
            }
        }

        int total = matches.size();
        List<SkillGapResponse.SkillGapEntry> top = missingCounts.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                .limit(10)
                .map(e -> new SkillGapResponse.SkillGapEntry(
                        e.getKey(), e.getValue(), Math.round((e.getValue() * 1000.0 / total)) / 10.0))
                .toList();

        return new SkillGapResponse(top, total);
    }

    private String buildContext(UUID userId) {
        StringBuilder context = new StringBuilder();

        resumeRepository.findFirstByUserIdAndTypeAndIsActiveTrueOrderByCreatedAtDesc(userId, Resume.Type.MASTER)
                .ifPresentOrElse(
                        resume -> context.append("Master resume summary: ")
                                .append(truncate(resume.getRawText(), 1500)).append("\n\n"),
                        () -> context.append("No master resume uploaded yet.\n\n")
                );

        List<Application> applications = applicationRepository.findByUserIdOrderByLastActivityAtDesc(userId);
        if (!applications.isEmpty()) {
            Map<String, Long> byStage = applications.stream()
                    .collect(Collectors.groupingBy(a -> a.getStage().name(), Collectors.counting()));
            context.append("Current application pipeline: ").append(byStage).append("\n\n");
        }

        SkillGapResponse skillGaps = skillGapAnalysis(userId);
        if (!skillGaps.topMissingSkills().isEmpty()) {
            String gapsSummary = skillGaps.topMissingSkills().stream()
                    .limit(5)
                    .map(e -> e.skill() + " (missing from " + e.missingFromPct() + "% of scored jobs)")
                    .collect(Collectors.joining(", "));
            context.append("Most common missing skills across scored jobs: ").append(gapsSummary).append("\n\n");
        }

        return context.isEmpty() ? "No profile data available yet." : context.toString();
    }

    private String truncate(String text, int maxChars) {
        return text.length() <= maxChars ? text : text.substring(0, maxChars) + "…";
    }
}
