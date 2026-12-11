package com.jobos.resume.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

/**
 * pgvector's `vector` column type has no first-class Hibernate mapping without pulling in
 * an extra ORM-extension dependency. Since it's exactly one column, plain JDBC is simpler
 * and just as correct — this class is the only place that touches it directly.
 */
@Repository
@RequiredArgsConstructor
public class ResumeEmbeddingDao {

    private final JdbcTemplate jdbcTemplate;

    public void copyEmbedding(UUID originalId, UUID destinationId) {
        jdbcTemplate.update("UPDATE resumes SET embedding = (SELECT embedding FROM resumes WHERE id = ?) WHERE id = ?",
                originalId, destinationId);
    }

    public void updateEmbedding(UUID resumeId, float[] embedding) {
        if (embedding == null || embedding.length != 768) {
            throw new IllegalArgumentException("Expected a 768-dimensional resume embedding.");
        }
        for (float value : embedding) {
            if (!Float.isFinite(value)) throw new IllegalArgumentException("Resume embedding contains a non-finite value.");
        }
        int rows = jdbcTemplate.update(
                "UPDATE resumes SET embedding = ?::vector WHERE id = ?",
                toVectorLiteral(embedding),
                resumeId
        );
        if (rows != 1) throw new IllegalStateException("Resume row was unavailable for embedding storage.");
    }

    public Optional<float[]> findEmbedding(UUID resumeId) {
        String literal = jdbcTemplate.queryForObject(
                "SELECT embedding::text FROM resumes WHERE id = ?",
                String.class,
                resumeId
        );
        return Optional.ofNullable(literal).map(this::parseVectorLiteral);
    }

    /** Cosine similarity computed in Postgres itself via the `<=>` operator (pgvector). */
    public double cosineDistance(UUID resumeId, float[] otherEmbedding) {
        Double distance = jdbcTemplate.queryForObject(
                "SELECT embedding <=> ?::vector FROM resumes WHERE id = ?",
                Double.class,
                toVectorLiteral(otherEmbedding),
                resumeId
        );
        return distance != null ? distance : 2.0; // max possible cosine distance as a safe fallback
    }

    private String toVectorLiteral(float[] embedding) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < embedding.length; i++) {
            if (i > 0) sb.append(",");
            sb.append(embedding[i]);
        }
        return sb.append("]").toString();
    }

    private float[] parseVectorLiteral(String literal) {
        String trimmed = literal.replace("[", "").replace("]", "");
        if (trimmed.isBlank()) return new float[0];
        String[] parts = trimmed.split(",");
        float[] result = new float[parts.length];
        for (int i = 0; i < parts.length; i++) {
            result[i] = Float.parseFloat(parts[i].trim());
        }
        return result;
    }
}
