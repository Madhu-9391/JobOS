package com.jobos.account.service;

import com.jobos.account.dto.DataExportResponse;
import com.jobos.account.dto.ProfileResponse;
import com.jobos.account.dto.UpdateProfileRequest;
import com.jobos.aiprovider.service.UserAiProviderService;
import com.jobos.discovery.service.DiscoveryPurger;
import com.jobos.application.entity.Application;
import com.jobos.application.repository.ApplicationRepository;
import com.jobos.auth.entity.User;
import com.jobos.auth.repository.UserRepository;
import com.jobos.auth.security.RefreshTokenService;
import com.jobos.common.exception.AuthException;
import com.jobos.jobs.entity.Job;
import com.jobos.jobs.repository.JobRepository;
import com.jobos.referral.repository.ContactRepository;
import com.jobos.resume.entity.Resume;
import com.jobos.resume.repository.ResumeRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Deletion here is a soft delete (users.deleted_at), matching every repository query
 * throughout the app that already filters on `deletedAtIsNull` — the row and the user's data
 * stay in place (nothing else cascades on this), but the account can no longer log in and the
 * email becomes available for a fresh registration. A true hard-delete/data-wipe is a bigger,
 * more dangerous operation (cascading through every table with a user_id FK) that deserves
 * its own deliberate design rather than being bolted on here.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class AccountService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final RefreshTokenService refreshTokenService;
    private final ResumeRepository resumeRepository;
    private final ApplicationRepository applicationRepository;
    private final ContactRepository contactRepository;
    private final JobRepository jobRepository;
    private final UserAiProviderService userAiProviderService;
    private final DiscoveryPurger discoveryPurger;

    @Transactional(readOnly = true)
    public ProfileResponse getProfile(UUID userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new AuthException("USER_NOT_FOUND", "User not found"));
        return new ProfileResponse(
                user.getPhone(), user.getLinkedinUrl(), user.getGithubUrl(),
                user.getPortfolioUrl(), user.getWorkAuthorization(), user.getNoticePeriodDays()
        );
    }

    @Transactional
    public ProfileResponse updateProfile(UUID userId, UpdateProfileRequest request) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new AuthException("USER_NOT_FOUND", "User not found"));

        user.setPhone(request.phone());
        user.setLinkedinUrl(request.linkedinUrl());
        user.setGithubUrl(request.githubUrl());
        user.setPortfolioUrl(request.portfolioUrl());
        user.setWorkAuthorization(request.workAuthorization());
        user.setNoticePeriodDays(request.noticePeriodDays());
        userRepository.save(user);

        return getProfile(userId);
    }

    @Transactional
    public void deleteAccount(UUID userId, String providedPassword) {
        User user = userRepository.findById(userId)
                .filter(u -> u.getDeletedAt() == null)
                .orElseThrow(() -> new AuthException("USER_NOT_FOUND", "User not found"));

        if (user.getOauthProvider() == null) {
            // Local account - require password re-confirmation. This isn't the login check
            // (the user is already authenticated via JWT to reach this endpoint at all) -
            // it's a deliberate extra confirmation step so a hijacked-but-still-valid session
            // can't silently delete the account without the person re-proving they know the password.
            if (providedPassword == null || !passwordEncoder.matches(providedPassword, user.getPasswordHash())) {
                throw new AuthException("INVALID_CREDENTIALS", "Incorrect password");
            }
        }

        user.setDeletedAt(Instant.now());
        userRepository.save(user);

        refreshTokenService.revokeAllForUser(userId);
        userAiProviderService.purgeAllForUser(userId);
        discoveryPurger.purgeAllForUser(userId);

        log.info("Account soft-deleted for user {}", userId);
    }

    @Transactional(readOnly = true)
    public DataExportResponse exportData(UUID userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new AuthException("USER_NOT_FOUND", "User not found"));

        DataExportResponse.ProfileExport profile = new DataExportResponse.ProfileExport(
                user.getEmail(), user.getFullName(), user.getCreatedAt());

        DataExportResponse.ResumeExport resumeExport = resumeRepository
                .findFirstByUserIdAndTypeAndIsActiveTrueOrderByCreatedAtDesc(userId, Resume.Type.MASTER)
                .map(r -> new DataExportResponse.ResumeExport(r.getRawText(), r.getExtractedJson()))
                .orElse(null);

        List<DataExportResponse.ApplicationExport> applications = applicationRepository
                .findByUserIdOrderByLastActivityAtDesc(userId).stream()
                .map(application -> toApplicationExport(userId, application))
                .toList();

        List<DataExportResponse.ContactExport> contacts = contactRepository
                .findByUserIdAndActiveTrueOrderByCreatedAtDesc(userId).stream()
                .map(c -> new DataExportResponse.ContactExport(c.getCompany(), c.getName(), c.getRole(), c.getEmail()))
                .toList();

        return new DataExportResponse(profile, resumeExport, applications, contacts, Instant.now());
    }

    private DataExportResponse.ApplicationExport toApplicationExport(UUID userId, Application application) {
        Job job = jobRepository.findVisibleById(application.getJobId(), userId).orElse(null);
        return new DataExportResponse.ApplicationExport(
                job != null ? job.getTitle() : "Unknown",
                job != null ? job.getCompany() : "Unknown",
                application.getStage().name(),
                application.getAppliedAt(),
                application.getNotes()
        );
    }
}
