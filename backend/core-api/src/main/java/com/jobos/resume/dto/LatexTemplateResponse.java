package com.jobos.resume.dto;

import java.time.Instant;
import java.util.UUID;

/** Metadata only; template source is never echoed by the API. */
public record LatexTemplateResponse(
        UUID id,
        String originalFilename,
        Instant createdAt,
        Instant updatedAt
) {}
