package com.jobos.resume.service;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ResumeUploadProgressServiceTest {

    @Test
    void progressIsVisibleOnlyToItsOwningUserAndCanAdvanceToFallback() {
        ResumeUploadProgressService progress = new ResumeUploadProgressService();
        UUID uploadId = UUID.randomUUID();
        UUID owner = UUID.randomUUID();
        UUID otherUser = UUID.randomUUID();

        progress.begin(uploadId, owner, ResumeUploadProgressService.Stage.ANALYZING);
        assertEquals(ResumeUploadProgressService.Stage.ANALYZING, progress.getStage(uploadId, owner).orElseThrow());
        assertTrue(progress.getStage(uploadId, otherUser).isEmpty());

        progress.update(uploadId, owner, ResumeUploadProgressService.Stage.LOCAL_FALLBACK);
        assertEquals(ResumeUploadProgressService.Stage.LOCAL_FALLBACK, progress.getStage(uploadId, owner).orElseThrow());
    }
}
