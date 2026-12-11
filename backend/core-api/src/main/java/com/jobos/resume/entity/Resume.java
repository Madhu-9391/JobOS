package com.jobos.resume.entity;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "resumes")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Resume {

    @Id
    @GeneratedValue
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Type type;

    @Column(name = "job_id")
    private UUID jobId; // set only for TAILORED resumes

    @Builder.Default
    @Column(nullable = false)
    private int version = 1;

    @Column(name = "parent_resume_id")
    private UUID parentResumeId;

    @Column(name = "raw_text", nullable = false, columnDefinition = "text")
    private String rawText;

    @Column(name = "latex_source", columnDefinition = "text")
    private String latexSource;

    @Column(name = "pdf_object_key")
    private String pdfObjectKey;

    @Column(name = "docx_object_key")
    private String docxObjectKey;

    /** Skills, projects, experience, education, keywords — see Module 1's extraction schema. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "extracted_json", columnDefinition = "jsonb")
    private JsonNode extractedJson;

    // NOTE: the `embedding vector(768)` column deliberately is NOT mapped here. Hibernate has
    // no first-class pgvector support without an extra dependency, and this one column is
    // easiest to manage with a couple of plain JDBC statements — see ResumeEmbeddingDao.
    @Transient
    private float[] embedding;

    @Column(name = "ats_score")
    private Integer atsScore;

    @Builder.Default
    @Column(name = "is_active", nullable = false)
    private boolean isActive = true;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    public enum Type {
        MASTER, TAILORED
    }
}
