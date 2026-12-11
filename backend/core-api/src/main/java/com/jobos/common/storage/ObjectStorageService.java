package com.jobos.common.storage;

import io.minio.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.concurrent.TimeUnit;

@Service
@RequiredArgsConstructor
@Slf4j
public class ObjectStorageService {

    private final MinioClient minioClient;

    @Value("${jobos.minio.resume-bucket}")
    private String resumeBucket;

    /** Uploads bytes under the given key and returns the key unchanged (callers store this in the DB). */
    public String upload(String bucket, String objectKey, byte[] content, String contentType) {
        try {
            minioClient.putObject(
                    PutObjectArgs.builder()
                            .bucket(bucket)
                            .object(objectKey)
                            .stream(new ByteArrayInputStream(content), content.length, -1)
                            .contentType(contentType)
                            .build()
            );
            return objectKey;
        } catch (Exception e) {
            throw new ObjectStorageException("Failed to upload " + objectKey + " to bucket " + bucket, e);
        }
    }

    public byte[] download(String bucket, String objectKey) {
        try (InputStream stream = minioClient.getObject(
                GetObjectArgs.builder().bucket(bucket).object(objectKey).build())) {
            return stream.readAllBytes();
        } catch (Exception e) {
            throw new ObjectStorageException("Failed to download " + objectKey + " from bucket " + bucket, e);
        }
    }

    /** Presigned URL so the frontend can download directly from MinIO without proxying through the API. */
    public String presignedDownloadUrl(String bucket, String objectKey) {
        try {
            return minioClient.getPresignedObjectUrl(
                    GetPresignedObjectUrlArgs.builder()
                            .method(io.minio.http.Method.GET)
                            .bucket(bucket)
                            .object(objectKey)
                            .expiry(1, TimeUnit.HOURS)
                            .build()
            );
        } catch (Exception e) {
            log.warn("Failed to generate presigned URL for {}/{}: {}", bucket, objectKey, e.getMessage());
            return null;
        }
    }

    public static class ObjectStorageException extends RuntimeException {
        public ObjectStorageException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
