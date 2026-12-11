package com.jobos.automationprefs.entity;

import jakarta.persistence.*;
import lombok.*;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "user_automation_preferences")
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class UserAutomationPreferences {
    @Id @Column(name = "user_id") private UUID userId;
    @Builder.Default @Column(name = "auto_discover_contacts", nullable = false) private boolean autoDiscoverContacts = false;
    @Builder.Default @Column(name = "auto_send_referrals", nullable = false) private boolean autoSendReferrals = false;
    @Builder.Default @Column(name = "auto_send_followups", nullable = false) private boolean autoSendFollowups = false;
    @Builder.Default @Column(name = "auto_submit_applications", nullable = false) private boolean autoSubmitApplications = false;
    @Builder.Default @Column(name = "allowed_auto_submit_domains", nullable = false, columnDefinition = "text") private String allowedAutoSubmitDomains = "";
    @Builder.Default @Column(name = "company_domain_mappings", nullable = false, columnDefinition = "text") private String companyDomainMappings = "";
    @Builder.Default @Column(name = "max_auto_submissions_per_day", nullable = false) private int maxAutoSubmissionsPerDay = 5;
    @Column(name = "auto_submission_reserved_on") private LocalDate autoSubmissionReservedOn;
    @Builder.Default @Column(name = "auto_submission_reservations", nullable = false) private int autoSubmissionReservations = 0;
    @Column(name = "updated_at", nullable = false) private Instant updatedAt;
}
