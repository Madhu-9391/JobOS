package com.jobos.resume.service;

import com.github.difflib.DiffUtils;
import com.github.difflib.patch.AbstractDelta;
import com.github.difflib.patch.Patch;
import com.jobos.common.exception.AuthException;
import com.jobos.jobs.entity.Job;
import com.jobos.jobs.repository.JobRepository;
import com.jobos.jobs.service.AtsScoringService;
import com.jobos.resume.dto.ResumeDiffResponse;
import com.jobos.resume.entity.Resume;
import com.jobos.resume.repository.ResumeRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ResumeDiffService {

    private final ResumeRepository resumeRepository;
    private final JobRepository jobRepository;
    private final AtsScoringService atsScoringService;

    public ResumeDiffResponse computeDiff(UUID userId, UUID tailoredResumeId) {
        Resume tailored = resumeRepository.findById(tailoredResumeId)
                .filter(r -> r.getUserId().equals(userId) && r.getType() == Resume.Type.TAILORED)
                .orElseThrow(() -> new AuthException("RESUME_NOT_FOUND", "Tailored resume not found"));

        var metadata = tailored.getExtractedJson();
        var original = metadata != null && metadata.hasNonNull("baselineMasterId")
                ? resumeRepository.findByIdAndUserId(UUID.fromString(metadata.get("baselineMasterId").asText()), userId)
                    .filter(resume -> resume.getType() == Resume.Type.MASTER)
                : resumeRepository.findFirstByUserIdAndTypeAndIsActiveTrueOrderByCreatedAtDesc(userId, Resume.Type.MASTER);
        Resume masterResume = original
                .orElseThrow(() -> new AuthException("NO_MASTER_RESUME", "Master resume not found"));

        Job job = jobRepository.findVisibleById(tailored.getJobId(), userId)
                .orElseThrow(() -> new AuthException("JOB_NOT_FOUND", "Job not found"));

        List<String> masterLines = List.of(masterResume.getRawText().split("\\r?\\n"));
        List<String> tailoredLines = List.of(tailored.getRawText().split("\\r?\\n"));

        Patch<String> patch = DiffUtils.diff(masterLines, tailoredLines);
        List<ResumeDiffResponse.DiffLine> diffLines = new ArrayList<>();

        int cursor = 0;
        for (AbstractDelta<String> delta : patch.getDeltas()) {
            // Unchanged lines before this delta
            while (cursor < delta.getSource().getPosition()) {
                diffLines.add(new ResumeDiffResponse.DiffLine("EQUAL", masterLines.get(cursor)));
                cursor++;
            }
            delta.getSource().getLines().forEach(line ->
                    diffLines.add(new ResumeDiffResponse.DiffLine("DELETE", line)));
            delta.getTarget().getLines().forEach(line ->
                    diffLines.add(new ResumeDiffResponse.DiffLine("INSERT", line)));
            cursor = delta.getSource().getPosition() + delta.getSource().size();
        }
        while (cursor < masterLines.size()) {
            diffLines.add(new ResumeDiffResponse.DiffLine("EQUAL", masterLines.get(cursor)));
            cursor++;
        }

        int atsBefore = metadata != null && metadata.path("baselineAtsScore").isInt()
                ? metadata.get("baselineAtsScore").intValue()
                : atsScoringService.score(masterResume, job).totalScore();
        int atsAfter = tailored.getAtsScore() != null
                ? tailored.getAtsScore()
                : atsScoringService.score(tailored, job).totalScore();

        List<String> masterSkills = extractSkills(masterResume);
        List<String> tailoredSkills = extractSkills(tailored);
        List<String> added = new ArrayList<>(tailoredSkills);
        added.removeAll(masterSkills);
        List<String> removed = new ArrayList<>(masterSkills);
        removed.removeAll(tailoredSkills);

        return new ResumeDiffResponse(added, removed, atsBefore, atsAfter, diffLines,
                storedSkills(metadata, "atsMatchedSkills"), storedSkills(metadata, "atsMissingSkills"));
    }

    private List<String> storedSkills(com.fasterxml.jackson.databind.JsonNode metadata, String key) {
        if (metadata == null || !metadata.path(key).isArray()) return null;
        List<String> skills = new ArrayList<>();
        metadata.path(key).forEach(node -> skills.add(node.asText()));
        return skills;
    }

    private List<String> extractSkills(Resume resume) {
        List<String> skills = new ArrayList<>();
        if (resume.getExtractedJson() != null && resume.getExtractedJson().has("skills")) {
            resume.getExtractedJson().get("skills").forEach(node -> skills.add(node.asText()));
        }
        return skills;
    }
}
