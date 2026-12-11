package com.jobos.interviewprep.messaging;

import java.util.UUID;

public record GenerateInterviewPrepMessage(
        UUID taskId,
        UUID userId,
        UUID jobId,
        UUID interviewPrepId
) {
}
