package com.jobos.coverletter.messaging;

import java.util.UUID;

public record GenerateCoverLetterMessage(
        UUID taskId,
        UUID userId,
        UUID jobId,
        UUID coverLetterId
) {
}
