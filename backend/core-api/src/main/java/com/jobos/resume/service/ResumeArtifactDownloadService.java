package com.jobos.resume.service;

import com.jobos.common.exception.AuthException;
import com.jobos.common.storage.ObjectStorageService;
import com.jobos.resume.dto.ResumeDownloadResponse;
import com.jobos.resume.entity.Resume;
import com.jobos.resume.repository.ResumeRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ResumeArtifactDownloadService {

    private final ResumeRepository resumeRepository;
    private final ObjectStorageService objectStorageService;

    @Value("${jobos.minio.resume-bucket}")
    private String resumeBucket;

    @Transactional(readOnly = true)
    public byte[] getDownloadBytes(UUID userId, UUID resumeId, String requestedFormat) {
        String format = requestedFormat == null ? "" : requestedFormat.trim().toLowerCase(Locale.ROOT);
        if (!format.equals("pdf") && !format.equals("docx")) {
            throw new AuthException("INVALID_RESUME_FORMAT", "Choose PDF or DOCX format.");
        }

        Resume resume = resumeRepository.findByIdAndUserId(resumeId, userId)
                .orElseThrow(() -> new AuthException("RESUME_NOT_FOUND", "Resume version not found."));
        if (resume.getType() != Resume.Type.TAILORED) {
            throw new AuthException("RESUME_ARTIFACT_NOT_AVAILABLE", "Download files are available for tailored resume versions.");
        }

        String objectKey = format.equals("pdf") ? resume.getPdfObjectKey() : resume.getDocxObjectKey();
        if (objectKey == null || objectKey.isBlank()) {
            throw new AuthException("RESUME_ARTIFACT_NOT_AVAILABLE",
                    "This resume version does not have a " + format.toUpperCase(Locale.ROOT) + " file. Regenerate it after configuring the document compiler.");
        }
        return objectStorageService.download(resumeBucket, objectKey);
    }

    @Transactional(readOnly = true)
    public ResumeDownloadResponse getDownload(UUID userId, UUID resumeId, String requestedFormat) {
        String format = requestedFormat == null ? "" : requestedFormat.trim().toLowerCase(Locale.ROOT);
        if (!format.equals("pdf") && !format.equals("docx")) {
            throw new AuthException("INVALID_RESUME_FORMAT", "Choose PDF or DOCX format.");
        }

        Resume resume = resumeRepository.findByIdAndUserId(resumeId, userId)
                .orElseThrow(() -> new AuthException("RESUME_NOT_FOUND", "Resume version not found."));
        if (resume.getType() != Resume.Type.TAILORED) {
            throw new AuthException("RESUME_ARTIFACT_NOT_AVAILABLE", "Download files are available for tailored resume versions.");
        }

        String objectKey = format.equals("pdf") ? resume.getPdfObjectKey() : resume.getDocxObjectKey();
        if (objectKey == null || objectKey.isBlank()) {
            throw new AuthException("RESUME_ARTIFACT_NOT_AVAILABLE",
                    "This resume version does not have a " + format.toUpperCase(Locale.ROOT) + " file. Regenerate it after configuring the document compiler.");
        }

        String downloadUrl = objectStorageService.presignedDownloadUrl(resumeBucket, objectKey);
        if (downloadUrl == null || downloadUrl.isBlank()) {
            throw new AuthException("RESUME_DOWNLOAD_UNAVAILABLE", "The download link could not be created. Try again shortly.");
        }
        return new ResumeDownloadResponse(format, downloadUrl);
    }
}
