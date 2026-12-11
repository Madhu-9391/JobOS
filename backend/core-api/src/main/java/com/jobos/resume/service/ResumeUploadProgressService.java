package com.jobos.resume.service;

import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

@Service
public class ResumeUploadProgressService {

    private static final Duration EXPIRY = Duration.ofMinutes(30);
    private final ConcurrentMap<UUID, Progress> uploads = new ConcurrentHashMap<>();

    public enum Stage {
        EXTRACTING_TEXT,
        ANALYZING,
        LOCAL_AI,
        LOCAL_FALLBACK,
        PARTIAL_EXTRACTION,
        GENERATING_EMBEDDING,
        COMPLETE,
        FAILED
    }

    public void begin(UUID uploadId, UUID userId, Stage stage) {
        removeExpired();
        uploads.put(uploadId, new Progress(userId, stage, Instant.now()));
    }

    public void update(UUID uploadId, UUID userId, Stage stage) {
        if (uploadId == null) return;
        uploads.computeIfPresent(uploadId, (id, current) ->
                current.userId().equals(userId) ? new Progress(userId, stage, Instant.now()) : current);
    }

    public Optional<Stage> getStage(UUID uploadId, UUID userId) {
        Progress progress = uploads.get(uploadId);
        if (progress == null) return Optional.empty();
        if (Instant.now().isAfter(progress.updatedAt().plus(EXPIRY))) {
            uploads.remove(uploadId, progress);
            return Optional.empty();
        }
        return progress.userId().equals(userId) ? Optional.of(progress.stage()) : Optional.empty();
    }

    private void removeExpired() {
        Instant cutoff = Instant.now().minus(EXPIRY);
        uploads.entrySet().removeIf(entry -> entry.getValue().updatedAt().isBefore(cutoff));
    }

    private record Progress(UUID userId, Stage stage, Instant updatedAt) {
    }
}
