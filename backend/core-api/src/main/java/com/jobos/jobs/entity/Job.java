package com.jobos.jobs.entity;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "jobs")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Job {

    @Id
    @GeneratedValue
    private UUID id;

    @Column(nullable = false)
    private String source;

    @Column(name = "source_job_id", nullable = false)
    private String sourceJobId;

    @Column(nullable = false, length = 500)
    private String title;

    @Column(nullable = false)
    private String company;

    private String location;

    @Enumerated(EnumType.STRING)
    @Column(name = "remote_type")
    private RemoteType remoteType;

    @Column(name = "salary_min")
    private BigDecimal salaryMin;

    @Column(name = "salary_max")
    private BigDecimal salaryMax;

    @Column(name = "experience_years_min")
    private Integer experienceYearsMin;

    @Column(name = "experience_years_max")
    private Integer experienceYearsMax;

    @Column(nullable = false, columnDefinition = "text")
    private String description;

    @Column(name = "requires_visa_sponsorship")
    private Boolean requiresVisaSponsorship;

    @Column(name = "apply_url", nullable = false, length = 1000)
    private String applyUrl;

    private LocalDate deadline;

    @Column(name = "company_rating")
    private BigDecimal companyRating;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "raw_json", columnDefinition = "jsonb")
    private JsonNode rawJson;

    @Column(name = "scraped_at", nullable = false)
    private Instant scrapedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "company_watch_id")
    private UUID companyWatchId;

    @Column(name = "last_verified_at")
    private Instant lastVerifiedAt;

    @Column(name = "closed_at")
    private Instant closedAt;

    public enum RemoteType {
        REMOTE, HYBRID, ONSITE
    }

    /** Null = a public posting from a job-board API, visible to everyone. Otherwise only this user sees and scores it. */
    @Column(name = "owner_user_id")
    private UUID ownerUserId;

    /** Normalised company + title + location; identifies the same posting arriving from two sources. */
    @Column(length = 64)
    private String fingerprint;
}
